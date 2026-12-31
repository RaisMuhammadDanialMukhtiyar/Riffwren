package dev.zoop.player

import android.content.*
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.TextureView
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import org.videolan.libvlc.interfaces.IVLCVout
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import java.util.concurrent.Executors

/**
 * libVLC 3.7.8 considers every TextureView ready before it has its Surface.
 * Two available textures therefore call onSurfaceCreated twice, throwing "invalid
 * state" on the second callback. Use the holder API for the already-live caption
 * texture so VLC waits for both surfaces. The texture belongs to CaptionOverlay.
 */
private class CaptionHolder(view:TextureView,val target:Surface):SurfaceView(view.context){
    private val delegate=super.getHolder()
    private val bridge=object:SurfaceHolder by delegate{
        override fun getSurface()=target
    }
    override fun getHolder():SurfaceHolder=bridge
}

internal class CompatibilityOutput{
    private var caption:Surface?=null
    private val main=Handler(Looper.getMainLooper())
    private var retry:Runnable?=null
    fun detach(output:IVLCVout){
        retry?.let{main.removeCallbacks(it)}
        retry=null
        if(output.areViewsAttached())output.detachViews()
        caption?.release()
        caption=null
    }
    fun attach(output:IVLCVout,video:TextureView,subtitles:TextureView?,layout:IVLCVout.OnNewVideoLayoutListener){
        detach(output)
        if(video.isAvailable&&subtitles?.isAvailable==true){
            try{
                val surface=Surface(checkNotNull(subtitles.surfaceTexture))
                caption=surface
                check(surface.isValid)
                val layer=CaptionHolder(subtitles,surface)
                output.setVideoView(video)
                output.setSubtitlesView(layer)
                output.attachViews(layout)
                return
            }catch(_:RuntimeException){
                detach(output)
            }
        }
        // Start the picture even if Android has not created the subtitle texture yet.
        output.setVideoView(video)
        output.attachViews(layout)
        if(subtitles!=null&&(!subtitles.isAvailable||!video.isAvailable)){
            retry=object:Runnable{
                private var remaining=30
                override fun run(){
                    if(retry!==this||!output.areViewsAttached())return
                    if(video.isAvailable&&subtitles.isAvailable)attach(output,video,subtitles,layout)
                    else if(--remaining>0)main.postDelayed(this,60)
                }
            }.also{main.postDelayed(it,60)}
        }
    }
}

/** Local fallback only. Never pass an untrusted network location to the native player. */
internal class CompatibilityPlayback(
    private val app:Context,
    private var view:TextureView,
    private val subtitles:TextureView?,
    private val entry:Entry,
    private val software:Boolean,
    private val start:Long,
    play:Boolean,
    private val changed:()->Unit,
    private val geometry:(Int,Int,Float)->Unit,
    private val finished:()->Unit,
    private val failed:(String)->Unit
){
    companion object {private val io=Executors.newSingleThreadExecutor()}
    private val main=Handler(Looper.getMainLooper())
    private val audio=app.getSystemService(AudioManager::class.java)
    private var core:LibVLC?=null
    private var player:MediaPlayer?=null
    private val surfaces=CompatibilityOutput()
    private val descriptors=mutableListOf<ParcelFileDescriptor>()
    @Volatile private var closed=false
    private var initialized=false
    private var resumeOnFocus=false
    private var focused=false
    var ended=false
        private set
    var wants=play
        private set
    var playing=false
        private set
    var buffering=true
        private set
    @Volatile private var rateRequest=0L
    var rate=1f
        set(value){
            if(value==field||closed)return
            field=value
            val mp=player?:return
            // Serialize native rate changes with stop. Drop any superseded drag updates.
            val ticket=++rateRequest
            io.execute{if(!closed&&ticket==rateRequest)mp.setRate(value)}
        }
    var gain=100
        set(value){field=value;player?.setVolume(value)}
    private var musicEq:MusicEq?=null
    private var nativeEq:MediaPlayer.Equalizer?=null
    fun configureMusic(settings:MusicEq){
        if(!entry.audio||closed)return
        musicEq=settings
        val mp=player?:return
        if(!settings.active&&nativeEq==null)return
        runCatching{
            val eq=if(!settings.active)null else (nativeEq?:MediaPlayer.Equalizer.create()).apply{
                setPreAmp(settings.preamp*.5f)
                for(i in 0 until MediaPlayer.Equalizer.getBandCount()){
                    setAmp(i,settings.at(MediaPlayer.Equalizer.getBandFrequency(i)))
                }
            }
            mp.setEqualizer(eq)
            nativeEq=eq
        }
    }
    private var pending=start
    private var openingAt=0L
    val time get()=if(!initialized)pending else player?.time?.coerceAtLeast(0)?:0L
    val length get()=player?.length?.takeIf{it>0}?:entry.lengthMs
    val label get()=if(software)"LibVLC · software" else "LibVLC · automatic"
    var audioDelay=0L
    var subDelay=0L
    var mute=false
    var noSub=false
    var savedAudio=-1
    var savedSubtitle=-1
    private var caption:Uri?=null
    private var extraAudio:Uri?=null
    private val noisy=object:BroadcastReceiver(){
        override fun onReceive(context:Context,intent:Intent){pause()}
    }
    private val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(if(entry.audio)AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener({event->
            if(!closed)when(event){
                AudioManager.AUDIOFOCUS_GAIN->{focused=true;if(resumeOnFocus)play()}
                AudioManager.AUDIOFOCUS_LOSS->{focused=false;pause()}
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK->{
                    val previous=wants;pause();resumeOnFocus=previous
                }
            }
        },main).build()
    private fun obtainFocus():Boolean{
        if(!focused)focused=audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if(!focused){wants=false;failed("Audio focus unavailable. Pause other media and retry.")}
        return focused
    }
    private val resized=android.view.View.OnLayoutChangeListener{_,l,t,r,b,_,_,_,_->
        if(r>l&&b>t)player?.vlcVout?.setWindowSize(r-l,b-t)
    }
    fun bind(target:TextureView){
        view.removeOnLayoutChangeListener(resized)
        view=target
        if(entry.audio)return
        val output=player?.vlcVout?:return
        surfaces.attach(output,view,subtitles){_,w,h,vw,vh,num,den->
            if(!closed)geometry(if(vw>0)vw else w,if(vh>0)vh else h,if(num>0&&den>0)num.toFloat()/den else 1f)
        }
        view.addOnLayoutChangeListener(resized)
        if(view.width>0&&view.height>0)output.setWindowSize(view.width,view.height)
    }
    fun open(sub:Uri?,extra:Uri?){
        caption=sub
        app.registerReceiver(noisy,IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),Context.RECEIVER_NOT_EXPORTED)
        io.execute{
            val files=mutableListOf<ParcelFileDescriptor>()
            var library:LibVLC?=null
            val result=runCatching{
                fun read(uri:Uri):ParcelFileDescriptor{
                    require(uri.scheme=="content"||uri.scheme=="file")
                    val fd=try{app.contentResolver.openFileDescriptor(uri,"r")}
                    catch(error:Exception){
                        val alternate=LocalMediaSource.alternate(app,uri)?:throw error
                        app.contentResolver.openFileDescriptor(alternate,"r")
                    }
                    return requireNotNull(fd).also{files.add(it)}
                }
                val fd=read(Uri.parse(entry.uri))
                val sound=extra?.let{read(it).fd}
                val options=arrayListOf("--audio-time-stretch","--no-video-title-show",
                    "--android-display-chroma=RV32","--no-sub-autodetect-file")
                // Keep hardware video acceleration independent of Dolby audio decoding.
                if(!entry.audio)options.addAll(listOf("--no-mediacodec-audio","--aout=android_audiotrack"))
                val lib=LibVLC(app,options)
                library=lib
                Triple(lib,fd,sound)
            }
            main.post{
                if(closed||result.isFailure){
                    files.forEach{runCatching{it.close()}};library?.release()
                    if(!closed)error("Compatibility playback could not open this local file.")
                    return@post
                }
                val (lib,fd,sound)=result.getOrThrow()
                core=lib;descriptors.addAll(files)
                extraAudio=sound?.let{Uri.parse("fd://$it")}
                runCatching{
                    val mp=MediaPlayer(lib)
                    player=mp
                    if(!entry.audio){
                        // "stereo" is a VLC channel mode. Android still chooses the physical output.
                        mp.setAudioDigitalOutputEnabled(false)
                        mp.setAudioOutputDevice("stereo")
                    }
                    musicEq?.let(::configureMusic)
                    val media=Media(lib,fd.fileDescriptor)
                    try{
                        // At 2x, 250 ms of media only covers 125 ms of real output time.
                        // Keep more local audio ready for speed changes and Bluetooth latency.
                        media.addOption(if(entry.audio)":file-caching=250" else ":file-caching=750")
                        media.setHWDecoderEnabled(!software,false)
                        val prefs=app.getSharedPreferences("zoop",Context.MODE_PRIVATE)
                        for((key,option) in listOf("audioLanguage" to "audio-language","subtitleLanguage" to "sub-language")){
                            val lang=prefs.getString(key,"").orEmpty()
                            if(lang.isNotBlank()&&(key!="subtitleLanguage"||caption==null))media.addOption(":$option=$lang")
                        }
                        if(software)media.addOption(":codec=avcodec,all")
                        openingAt=pending
                        if(openingAt>0)media.addOption(":start-time="+openingAt/1000.0)
                        if(!wants)media.addOption(":start-paused")
                        mp.media=media
                    }finally{media.release()}
                    mp.setEventListener{item->if(!closed)event(item)}
                    // A cached decoder can be ready before Android supplies the two textures.
                    // Wait only for missing outputs, with a bounded single-output fallback.
                    fun start(remaining:Int){
                        if(closed||player!==mp)return
                        if(remaining>0&&subtitles!=null&&view.isShown&&(!view.isAvailable||!subtitles.isAvailable)){
                            main.postDelayed({start(remaining-1)},16L)
                            return
                        }
                        runCatching{
                            bind(view)
                            if(!wants||obtainFocus()){
                                mp.setRate(rate)
                                mp.play()
                            }
                        }.onFailure{error("Compatibility playback could not start ("+it.javaClass.simpleName+").")}
                    }
                    start(6)
                }.onFailure{error("Compatibility playback could not start ("+it.javaClass.simpleName+").")}
            }
        }
    }
    private fun event(e:MediaPlayer.Event){
        when(e.type){
            MediaPlayer.Event.Buffering->{buffering=e.buffering<100f;changed()}
            MediaPlayer.Event.Vout->player?.currentVideoTrack?.let{track->
                val pixel=if(track.sarNum>0&&track.sarDen>0)track.sarNum.toFloat()/track.sarDen else 1f
                if(track.orientation in 4..7)geometry(track.height,track.width,1f/pixel)
                else geometry(track.width,track.height,pixel)
            }
            MediaPlayer.Event.Playing->{
                playing=true;buffering=false
                val mp=player?:return
                if(!initialized){
                    initialized=true
                    if(pending!=openingAt&&mp.isSeekable)mp.setTime(pending)
                    mp.setVolume(gain);mp.setRate(rate)
                    delays()
                    caption?.let{mp.addSlave(IMedia.Slave.Type.Subtitle,it,true)}
                    extraAudio?.let{mp.addSlave(IMedia.Slave.Type.Audio,it,true)}
                    if(mute)mp.setAudioTrack(-1) else if(savedAudio>=0)mp.setAudioTrack(savedAudio)
                    if(noSub)mp.setSpuTrack(-1) else if(savedSubtitle>=0)mp.setSpuTrack(savedSubtitle)
                }
                if(!wants)mp.pause()
                changed()
            }
            MediaPlayer.Event.Paused->{playing=false;buffering=false;changed()}
            MediaPlayer.Event.LengthChanged->changed()
            MediaPlayer.Event.EndReached->{
                ended=true;playing=false;wants=false;buffering=false;changed()
                main.post{if(!closed)finished()}
            }
            MediaPlayer.Event.EncounteredError->error("The compatibility decoder could not play this file. Check the file and its tracks.")
        }
    }
    private fun error(message:String){
        wants=false;playing=false;buffering=false
        changed();failed(message)
    }
    fun attachCaption(uri:Uri):Boolean{
        if(closed)return false
        caption=uri
        noSub=false
        return !initialized||player?.addSlave(IMedia.Slave.Type.Subtitle,uri,true)==true
    }
    fun delays(){player?.setAudioDelay(audioDelay*1000);player?.setSpuDelay(subDelay*1000)}
    fun play(){
        resumeOnFocus=false
        if(!obtainFocus())return
        wants=true
        player?.play()
    }
    fun pause(){
        resumeOnFocus=false;wants=false
        if(playing)player?.pause()
    }
    fun seek(ms:Long):Boolean{
        if(!initialized){pending=ms;return true}
        val mp=player?:return false
        return mp.isSeekable&&mp.setTime(ms)>=0
    }
    fun tracks(text:Boolean):List<Pair<Int,String>>{
        val mp=player?:return emptyList()
        return (if(text)mp.spuTracks else mp.audioTracks).orEmpty().filter{it.id>=0}.map{it.id to (it.name?:"Track "+it.id)}
    }
    fun selected(text:Boolean)=if(text)player?.spuTrack else player?.audioTrack
    fun select(text:Boolean,id:Int)=if(text)player?.setSpuTrack(id)==true else player?.setAudioTrack(id)==true
    fun close(){
        if(closed)return
        closed=true // Pending opens still need to release their descriptors and native core.
        runCatching{app.unregisterReceiver(noisy)}
        audio.abandonAudioFocusRequest(focus)
        val mp=player;val lib=core
        player=null;core=null
        view.removeOnLayoutChangeListener(resized)
        mp?.setEventListener(null)
        mp?.vlcVout?.let{surfaces.detach(it)}
        if(playing)mp?.pause()
        io.execute{
            runCatching{mp?.stop()}
            main.post{
                mp?.release();lib?.release()
                descriptors.forEach{runCatching{it.close()}};descriptors.clear()
            }
        }
    }
}
