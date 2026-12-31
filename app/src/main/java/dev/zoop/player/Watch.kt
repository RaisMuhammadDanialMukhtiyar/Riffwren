@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.content.Intent
import android.view.accessibility.CaptioningManager
import androidx.media3.exoplayer.SeekParameters
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.*

import android.view.*
import android.widget.*
import androidx.media3.common.*
import androidx.media3.common.text.CueGroup
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.Subtitle
import kotlin.math.*

class Watch @JvmOverloads constructor(val a:MainActivity,initial:List<Entry>,startIndex:Int=0):Player.Listener{
    val queue=initial.toMutableList()
    private var index=startIndex
    val now get()=queue[index]
    private var engine=PlaybackEngine(a,a.prefs.getInt("decoder",0),!now.audio)
    private val p get()=engine.player
    private val host=FrameLayout(a)
    private var photo=a.photoView(true)
    private val screen=TextureView(a).apply{visibility=View.GONE}
    private val direct=SurfaceView(a).apply{visibility=View.GONE}
    private var bound:View?=null
    private var textureFallback=false
    private val audio=FrameLayout(a)
    private var artPanel:FrameLayout?=null
    private var coverArt:ImageView?=null
    private var coverTimeout:Runnable?=null
    private var backdrop:AlbumBackdrop?=null
    var musicColor=a.musicAccent
        private set
    val musicFormat get():String{
        val format=if(compat==null)p.audioFormat else null
        return listOfNotNull(format?.sampleRate?.takeIf{it>0}?.let{
            if(it%1000==0)"${it/1000} kHz" else "${it/1000f} kHz"
        },format?.bitrate?.takeIf{it>0}?.let{"${it/1000} kbps"},now.ext.takeIf{it.isNotBlank()}).joinToString("  ·  ")
    }
    val musicTitle get()=p.mediaMetadata.title?.toString()?.takeIf{it.isNotBlank()}?:now.title
    val musicArtist get()=listOfNotNull(p.mediaMetadata.artist?:now.artist?.ifBlank{null},p.mediaMetadata.albumTitle).distinct()
        .joinToString(" - ").ifBlank{now.folder}
    val queueCount get()="${index+1} / ${queue.size}"
    val canSkipForward get()=index<queue.lastIndex||ending==3&&queue.size>1
    private var songLyrics=emptyList<Lyrics.Line>()
    private var lyricTrack:Pair<Tracks.Group,Int>?=null
    private var lyricsTicket=0
    val hasLyrics get()=now.audio&&(songLyrics.isNotEmpty()||lyricTrack!=null)
    private fun findLyrics(){
        val ticket=++lyricsTicket
        songLyrics=emptyList();lyricTrack=null
        if(!now.audio)return
        val item=now
        val encoding=a.prefs.getInt("subEncoding",0)
        subtitleWorker.execute{
            val lines=runCatching{Lyrics.load(a.applicationContext,item,encoding)}.getOrNull().orEmpty()
            handler.post{
                if(!stopped&&ticket==lyricsTicket&&lines.isNotEmpty()){
                    songLyrics=lines
                    deck.update()
                }
            }
        }
    }
    fun showLyrics(){
        if(!hasLyrics)return
        if(songLyrics.isEmpty())lyricTrack?.let{(group,i)->
            if(!group.isTrackSelected(i))select(group,i,false)
        }
        Lyrics.show(this,songLyrics){displayedCues.mapNotNull{it.text}.joinToString("\n")}
    }
    private val subtitles by lazy{
        CaptionOverlay(a,
            enabledForDrag={full&&!stopped&&!pip&&!now.audio&&!listenOnly&&!deck.editing&&!deck.locked&&!holding},
            nativeTrack={compat?.let{!it.noSub&&(it.selected(true)?:-1)>=0}==true},
            onPress={endHold();cancelTap();gestureOnly=false},
            onDrag={deck.hide()},
            onTap={deck.flip()})
    }
    private val caption get()=subtitles.text
    private val hudText=a.label("",16,a.onPlayerPanel,true)
    // Draw the numerals directly over the picture, independently of all themed controls.
    private val speedReadout=object:TextView(a){
        override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){
            super.onSizeChanged(w,h,ow,oh)
            if(h>0)paint.shader=android.graphics.LinearGradient(0f,0f,0f,h.toFloat(),
                intArrayOf(Color.WHITE,0xFFF7FCFF.toInt(),0xFFB5C7DE.toInt(),0xFFF7FBFF.toInt()),
                floatArrayOf(.14f,.44f,.69f,.87f),android.graphics.Shader.TileMode.CLAMP)
        }
    }.apply{
        gestureDigits()
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,40f)
        setTextColor(0xD4FFFFFF.toInt())
        setShadowLayer(dp(2).toFloat(),0f,dp(2).toFloat(),0x99071224.toInt())
        pad(6,5)
        maxLines=1
        visibility=View.INVISIBLE
    }
    private val lightBar=LevelRail(a,false)
    private val volumeBar=LevelRail(a,true)
    private fun brightnessLevel()=a.window.attributes.screenBrightness.takeIf{it>=0}?:runCatching{
                    android.provider.Settings.System.getInt(a.contentResolver,android.provider.Settings.System.SCREEN_BRIGHTNESS)/255f
                }.getOrDefault(.55f).coerceIn(.02f,1f)
    private val clearLevels=Runnable{lightBar.hide(true);volumeBar.hide(true)}
    internal fun hideLevels(){
        handler.removeCallbacks(clearLevels)
        lightBar.hide();volumeBar.hide()
    }
    private fun positionBars(){
        val safe=a.insets
        val usable=(host.height-safe.top-safe.bottom).coerceAtLeast(1)
        val height=minOf(dp(164),(usable*.40f).toInt())
        // Keep both rails clear of a thumb near the edge, including cutout insets.
        val safeWidth=(host.width-safe.left-safe.right).coerceAtLeast(1)
        val inset=(safeWidth*.21f-dp(18)).roundToInt().coerceAtLeast(dp(7))
        for(bar in listOf(lightBar,volumeBar)){
            val left=bar===lightBar
            bar.layoutParams=params(dp(36),height,Gravity.TOP or (if(left)Gravity.LEFT else Gravity.RIGHT)).apply{
                topMargin=safe.top+(usable-height)/2
                if(left)leftMargin=safe.left+inset else rightMargin=safe.right+inset
            }
        }
    }
    private val clearSpeed=Runnable{
        if(motion())speedReadout.animate().alpha(0f).setDuration(155).withEndAction{speedReadout.visibility=View.INVISIBLE}.start()
        else speedReadout.visibility=View.INVISIBLE
    }
    private val deck=ControlDeck(a,this)
    private val loading=ProgressBar(a).apply{
        visibility=View.GONE
        indeterminateTintList=android.content.res.ColorStateList.valueOf(a.glow)
    }
    private val handler=Handler(Looper.getMainLooper())
    private val showLoading=Runnable{if(!stopped&&suspendedAt==null)loading.visibility=View.VISIBLE}
    private fun buffering(active:Boolean){
        if(!active){
            handler.removeCallbacks(showLoading)
            loading.visibility=View.GONE
        }else if(loading.visibility!=View.VISIBLE&&!handler.hasCallbacks(showLoading)){
            // Brief seeks and decoder transitions shouldn't flash a partial spinner.
            handler.postDelayed(showLoading,350)
        }
    }
    private var compat:CompatibilityPlayback?=null
    private var playerMuted=false
    private var fallback:Boolean?=null // null = Media3, true = software, false = native auto
    private var cachedDecoder=false
    private var confirmedDecoder=false
    private fun decoderKey()="decoderPath2:"+now.modified+":"+now.bytes
    private fun rememberDecoder(){
        if(confirmedDecoder||now.audio||external!=null||a.prefs.getInt("decoder",0)!=0)return
        confirmedDecoder=true
        val path=if(fallback==true)2 else 1
        if(saved(decoderKey(),0)!=path)save(decoderKey(),path)
    }
    private var generation=0
    private var nativePlaying=false
    private var manualRotation=false
    private var sourceWidth=0
    private var loadedAt=0L
    private var firstFrame=false
    private val stream=android.media.AudioManager.STREAM_MUSIC
    private val mixer=a.getSystemService(android.media.AudioManager::class.java)
    private val volumeObserver=object:android.database.ContentObserver(handler){
        override fun onChange(selfChange:Boolean){if(!stopped&&suspendedAt==null)readVolume()}
    }
    val effectiveRate get()=if(holding)temporary else rate
    private val publishRate=Runnable{
        if(background&&!stopped&&suspendedAt==null)PlaybackService.instance?.refresh(this)
    }
    private fun setSpeed(value:Float,entering:Boolean?=null){
        val native=compat
        if(native!=null){
            native.rate=value
            if(background){
                handler.removeCallbacks(publishRate)
                handler.postDelayed(publishRate,80)
            }
        }else if(p.playbackParameters.speed!=value||p.playbackParameters.pitch!=1f){
            engine.prepareSpeed(value)
            if(entering==null)p.playbackParameters=PlaybackParameters(value,1f)
            else engine.performance.transition(p,value,entering)
        }
    }
    private fun pausePlayback(){compat?.pause()?:p.pause()}
    private fun playPlayback(){compat?.play()?:p.play()}
    private fun output()=floating?.getChildAt(0) as? TextureView?:screen
    // A rate change never switches surfaces. Only explicit picture operations,
    // floating mode and compatibility playback need a texture.
    fun refreshOutput(){
        if(stopped||suspendedAt!=null)return
        val video=!now.audio&&!listenOnly
        val texture=textureFallback||compat!=null||fallback!=null||a.videoTools.needsTexture
        val target=when{
            !video->null
            floating!=null||texture->output()
            else->direct
        }
        if(bound===target)return
        if(target!=null)target.visibility=View.VISIBLE
        when(target){
            direct->p.setVideoSurfaceView(direct)
            is TextureView->compat?.bind(target)?:p.setVideoTextureView(target)
            null->if(compat==null)p.clearVideoSurface()
        }
        bound=target
        setVisible(direct,target===direct)
        setVisible(screen,target===screen)
    }
    private fun resetCompatibility(restore:Boolean){
        generation++
        val old=compat?:return
        stopEmbedded()
        selectSidecar(null)
        sidecar=null
        compat=null;nativePlaying=false;old.close();subtitles.detachNative()
        bound=null
        if(restore){p.addListener(this);p.setPlaybackSpeed(rate)}
    }
    private fun openCompatibility(at:Long,play:Boolean,software:Boolean){
        endHold()
        if(compat==null){
            p.removeListener(this);p.stop();p.clearVideoSurface();bound=null;p.clearMediaItems()
            sound.close()
        }else resetCompatibility(false)
        fallback=software
        confirmedDecoder=false
        generation++
        clearCues()
        buffering(true)
        val ticket=generation
        val native=CompatibilityPlayback(a.applicationContext,output(),if(now.audio)null else subtitles.attachNative(),now,software,at,play,{
            val current=compat
            if(current!=null&&ticket==generation){
                buffering(current.buffering)
                if(current.playing!=nativePlaying){
                    nativePlaying=current.playing
                    updateSidecar.run()
                    updateEmbedded.run()
                    onIsPlayingChanged(nativePlaying)
                }
                if(background)PlaybackService.instance?.refresh(this)
                if(pip)runCatching{a.setPictureInPictureParams(pipParams())}
                deck.update()
            }
        },{width,height,pixel->
            if(ticket==generation&&width>0&&height>0){
                videoGeometry(width,height,pixel)
                rememberDecoder()
            }
        },{if(ticket==generation)onPlaybackStateChanged(Player.STATE_ENDED)},
          {msg->
              if(ticket==generation){
                  if(cachedDecoder&&!confirmedDecoder&&msg.startsWith("Compatibility")){
                      // A previously working path failed on this open. Retry Auto once.
                      cachedDecoder=false
                      save(decoderKey(),0)
                      handler.post{
                          if(ticket==generation&&!stopped&&suspendedAt==null){
                              resetCompatibility(true)
                              fallback=null
                              refreshOutput()
                              load(at,play)
                          }
                      }
                  }else failure(msg)
              }
          })
        compat=native
        refreshOutput()
        if(now.audio)native.configureMusic(MusicEq.read(a.prefs))
        native.rate=rate;native.gain=if(playerMuted)0 else maxOf(100,level)
        native.audioDelay=audioDelay;native.subDelay=subDelay
        native.mute=saved("track1",-1)==-2
        native.noSub=subtitlesOff
        native.savedAudio=saved("vlcTrack1",-1)
        native.savedSubtitle=saved("vlcTrack3",-1)
        val file=subtitle
        if(file!=null)native.noSub=true
        native.open(null,external)
        if(file!=null)prepareSidecar(native,file)
        deck.rebuild()
    }
    private fun recover(software:Boolean):Boolean{
        if(a.prefs.getInt("decoder",0)==1||compat!=null||fallback!=null||stopped||suspendedAt!=null)return false
        val ticket=generation
        val at=position
        handler.post{
            if(ticket==generation&&!stopped&&suspendedAt==null&&compat==null){
                openCompatibility(at,p.playWhenReady,software)
                hud(if(software)"Trying software decoding" else "Trying compatibility playback")
            }
        }
        return true
    }
    private fun checkSelection(){
        if(stopped||compat!=null||suspendedAt!=null)return
        val ready=p.playbackState==Player.STATE_READY
        if(!ready&&p.playbackState!=Player.STATE_BUFFERING)return
        val tracks=p.currentTracks
        val videoMissing=!now.audio&&!listenOnly&&!tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)&&tracks.containsType(C.TRACK_TYPE_VIDEO)
        val audioMissing=tracks.containsType(C.TRACK_TYPE_AUDIO)&&!tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)&&
            !p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO)
        // Don't finish buffering a file whose streams Android has already rejected.
        if(!ready&&!(videoMissing&&!tracks.isTypeSupported(C.TRACK_TYPE_VIDEO))&&
            !(audioMissing&&!tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)))return
        if(videoMissing||audioMissing){
            if(!recover(videoMissing))hud("Track unavailable · try Auto or SW")
        }
    }
    override fun onRenderedFirstFrame(){
        if(!firstFrame){
            firstFrame=true
            engine.firstFrameMs=SystemClock.elapsedRealtime()-loadedAt
        }
    }
    private var stopped=false
    private val sound=SoundTools(a)
    private val subtitleWorker=Executors.newSingleThreadExecutor()
    private var subtitleRequest=0
    private var prepared:Captions.Prepared?=null
    private var subSpeed=1000
    private var suspendedAt:Long?=null
    private var suspendedLength=0L
    private var suspendedTracks:TrackSelectionParameters?=null
    private var background=false
    private var videoBackgroundOverride:Boolean?=null
    fun clearBackgroundOverride(){videoBackgroundOverride=null}
    private var listenOnly=false
    private var ratio=0
    private var pointA:Long?=null
    private var pointB:Long?=null
    private var sleepUntil=0L
    private var sleepAtEnd=false
    private var lastSave=0L
    private val endNames=listOf("Stop","Play next","Loop one","Loop all","Close player")
    private fun endMode()=if(now.audio)a.prefs.getInt("music.endMode",1).coerceIn(0,4)
        else a.prefs.getInt("endMode",if(a.flag("autoNext",true))1 else 0)
    private var ending=endMode()
    val musicRepeat get()=when{
        pointB!=null->"A–B"
        pointA!=null->"A"
        ending==2->"1"
        ending==3->"All"
        else->""
    }
    val sleepActive get()=sleepAtEnd||sleepUntil>0
    private val shuffled=mutableListOf<Entry>()
    private var shuffle=false
    private val musicQueue=queue.all{it.audio}
    private var firstSelection=true
    private val recoverTracks=mutableSetOf<Int>()
    private val privateQueue=queue.any{a.collections.privateEntry(it)}
    private fun rememberKey(key:String)=!a.flag("incognito")&&!privateQueue&&when{
        key=="speed"->a.flag("rememberSpeed",true)
        key.startsWith("track")||key.startsWith("vlcTrack")||key=="externalSub"->a.flag("rememberTracks",true)
        else->true
    }
    private fun saved(key:String,default:Int)=if(rememberKey(key))a.prefs.getInt("watch:$key:"+now.uri,default) else default
    private fun save(key:String,value:Int){if(rememberKey(key))a.set("watch:$key:"+now.uri,value)}
    private var subtitlesOff=false
    fun restoreBrightness(){
        if(!full||pip)return
        val level=if(!now.audio&&a.flag("rememberBrightness"))a.prefs.getInt("videoBrightness",-1) else -1
        brightness(if(level in 2..100)level/100f else -1f)
    }
    fun autoPip(){
        if(full&&!pip&&!privateQueue&&!now.audio&&!listenOnly&&isPlaying&&
            a.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))command(Key.PIP)
    }
    private var rememberedSubtitle=false
    private var subtitle:Uri?=null
    private var captionType=CaptionType.SRT
    private var external:Uri?=null
    private var chooseExternal=false
    private var audioDelay=0L
    private var subDelay=0L
    // Display aspect includes rotation. The layout fallback must never force a
    // landscape rotation while a source of unknown dimensions is opening.
    private var videoAspect=now.displayRatio
    private val ar get()=videoAspect.takeIf{it>0f&&it.isFinite()}?:16f/9
    private var zoom=1f
    private var pip=false
    private var floating:FrameLayout?=null
    private val idleRelease=Runnable{
        if(!stopped&&background&&!wantsPlay&&!a.root.isShown)suspendPlayback()
    }
    private val modeNames=decoderNames
    val decoderName get()=if(compat!=null)if(fallback==true)"SW" else "VLC" else modeNames[a.prefs.getInt("decoder",0)]
    var level=100
        private set
    private fun initialRate()=if(now.audio)1f else PlaybackRules.speedPercent(saved("speed",a.defaultSpeed))/100f
    var rate=initialRate()
        private set
    var full=true
        private set
    val duration get()=if(suspendedAt!=null)suspendedLength else compat?.length?:p.duration.coerceAtLeast(0L)
    val position get()=suspendedAt?:compat?.time?:p.currentPosition.coerceAtLeast(0L)
    val isPlaying get()=!stopped&&suspendedAt==null&&(compat?.playing?:p.isPlaying)
    val wantsPlay get()=!stopped&&suspendedAt==null&&(compat?.wants?:(p.playWhenReady&&p.playbackState!=Player.STATE_ENDED&&p.playerError==null))
    private val progress=object:Runnable{
        override fun run(){
            if(stopped||suspendedAt!=null)return
            checkEmbedded()
            if(sleepUntil>0&&SystemClock.elapsedRealtime()>=sleepUntil){
                sleepUntil=0;endHold();pausePlayback();hud("Sleep timer finished")
            }
            // Keep direct rendering on working devices. Switch only if playback advances
            // without ever producing a frame on the direct surface.
            if(!firstFrame&&bound===direct&&full&&!pip&&isPlaying&&host.isShown&&
                SystemClock.elapsedRealtime()-loadedAt>2500&&p.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)){
                textureFallback=true
                refreshOutput()
            }
            val until=pointB
            if(until!=null&&isPlaying&&position>=until)seek(pointA?:0L)
            if(full&&!pip&&!holding&&host.isShown&&deck.controlsVisible)deck.update()
            if(isPlaying&&SystemClock.elapsedRealtime()-lastSave>6000)remember()
            handler.postDelayed(this,if(until!=null&&isPlaying)50L else if(!holding&&host.isShown&&deck.controlsVisible)350L else 1000L)
        }
    }
    private val clearHud=Runnable{hudText.visibility=View.GONE}
    private fun params(w:Int=MATCH,h:Int=MATCH,gravity:Int=Gravity.CENTER)=FrameLayout.LayoutParams(w,h,gravity)
    private fun dp(n:Int)=a.dp(n)
    private fun setVisible(v:View,yes:Boolean){v.visibility=if(yes)View.VISIBLE else View.GONE}
    init {
        a.volumeControlStream=stream
        runCatching{a.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI,true,volumeObserver)}
        PlaybackActions.active=WeakReference(this)
        host.setBackgroundColor(Color.BLACK)
        // The video owns the entire app window, including empty letterbox space.
        host.isClickable=true
        host.isMotionEventSplittingEnabled=false
        host.addView(photo,params())
        host.addView(direct,params())
        host.addView(screen,params())
        host.addView(audio,params())
        caption.gravity=Gravity.CENTER
        caption.setShadowLayer(4f,0f,1f,Color.BLACK)
        caption.visibility=View.GONE
        host.addView(subtitles,params())
        host.addView(loading,params(dp(42),dp(42)))
        host.addView(lightBar,params(dp(36),dp(146)))
        host.addView(volumeBar,params(dp(36),dp(146)))
        host.addView(deck,params())
        hudText.apply{
            pad(18,12);background=a.floatingSurface(16,true);visibility=View.GONE
            textSize=15f;setShadowLayer(0f,0f,0f,Color.TRANSPARENT)
        }
        host.addView(hudText,params(WRAP,WRAP))
        host.addView(speedReadout,params(WRAP,WRAP))
        host.addOnLayoutChangeListener{_,l,t,r,b,x,y,z,q->if(r-l!=z-x||b-t!=q-y)host.post{relayout()}}
        host.setOnTouchListener{_,e->handle(e)}
        a.root.addView(host,params())
        systemBars(!now.audio)
        orientation()
        connect()
        handler.post(progress)
    }
    private fun connect(){
        p.addListener(this)
        bound=null
        refreshOutput()
        sound.configure(engine.gain)
        if(now.audio)applyMusic(MusicEq.read(a.prefs))
        p.setPlaybackSpeed(rate)
        configureEngine()
        readVolume();applyGain()
    }
    fun applyOrientation(){manualRotation=false;orientation()}
    private fun orientation(){
        if(!full||pip)return
        if(manualRotation)return
        val mode=a.orientationMode
        val requested=when{
            mode==2->ActivityInfo.SCREEN_ORIENTATION_LOCKED
            !now.audio&&mode==3->ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            !now.audio&&mode==4->ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            mode==1->ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            now.audio||listenOnly||videoAspect<=0f||abs(ar-1f)<.02f->ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            ar>1f->ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else->ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        if(a.requestedOrientation!=requested)a.requestedOrientation=requested
    }
    fun applyLanguages(){
        if(stopped||suspendedAt!=null)return
        fun language(key:String)=a.prefs.getString(key,"")?.takeIf{it.isNotBlank()}
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(language("audioLanguage"))
            .setPreferredTextLanguage(if(rememberedSubtitle) null else language("subtitleLanguage"))
            .build()
    }
    private fun configureEngine(){
        p.setSeekParameters(if(a.flag("fastSeek"))SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT)
        p.setVideoChangeFrameRateStrategy(if(a.flag("matchFps",true))C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        p.setWakeMode(if(background)C.WAKE_MODE_LOCAL else C.WAKE_MODE_NONE)
    }
    fun restyle(){
        resetMusicVolume()
        host.setBackgroundColor(Color.BLACK)
        hudText.background=a.floatingSurface(16,true)
        hudText.setTextColor(a.onPlayerPanel)
        if(now.audio||listenOnly)audioArt()
        applyPhoto();relayout()
    }
    internal fun applyMusic(settings:MusicEq?){
        if(stopped||suspendedAt!=null||!now.audio&&settings!=null)return
        engine.gain.music.target=settings
        if(settings!=null)compat?.configureMusic(settings)
        val custom=settings?.enabled==true
        if(sound.musicEqualizer!=custom){
            sound.musicEqualizer=custom
            if(compat==null)sound.bind(p.audioSessionId)
        }
        if(now.audio&&full)deck.update()
    }
    fun applyAudioPreferences(){sound.configure(engine.gain)}
    fun refreshCaptions(){styleCaption()}
    internal fun avoidControls(top:Int){subtitles.avoidControls(top)}
    fun settingsChanged(){
        applyAudioPreferences()
        if(stopped||suspendedAt!=null)return
        orientation()
        styleCaption()
        ending=endMode()
        rate=initialRate()
        setSpeed(rate);configureEngine()
        updateBackground();relayout()
    }
    fun isBackgroundActive()=background&&!stopped&&suspendedAt==null
    private val backgroundKey get()=if(now.audio||listenOnly)"audioBackground" else "background"
    private val backgroundDefault get()=now.audio||listenOnly
    val usesCompatibility get()=compat!=null
    private fun updateBackground(){
        val requested=if(backgroundKey=="background")videoBackgroundOverride?:a.flag("background")
            else a.flag(backgroundKey,backgroundDefault)
        val enable=!privateQueue&&requested&&!stopped&&suspendedAt==null
        if(enable==background)return
        background=enable
        val intent=Intent(a,PlaybackService::class.java)
        if(enable)runCatching{a.startForegroundService(intent)}.onFailure{backgroundFailed()}
        else a.stopService(intent)
        if(!stopped&&suspendedAt==null)configureEngine()
    }
    internal fun backgroundFailed(){
        background=false
        configureEngine()
        a.popup("Background playback unavailable. Open Riffwren and try again.")
        if(!host.isShown)suspendPlayback()
    }
    fun remote(action:String){
        if(stopped||suspendedAt!=null)return
        when(action){
            "play"->if(!wantsPlay)toggle()
            "pause"->{endHold();pausePlayback()}
            "next"->command(Key.NEXT)
            "previous"->command(Key.PREV)
            "forward"->seek(position+a.skipSeconds*1000L)
            "rewind"->seek(position-a.skipSeconds*1000L)
            "stop"->a.exitPlayer()
        }
    }
    private fun pipParams()=PlaybackActions.pip(a,ar,wantsPlay)
    override fun onEvents(player:Player,events:Player.Events){
        if(stopped||suspendedAt!=null)return
        if(!full&&events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED,
            Player.EVENT_MEDIA_METADATA_CHANGED))a.renderMini()
        if(background){
            if(events.size()==1&&events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)){
                handler.removeCallbacks(publishRate);handler.postDelayed(publishRate,80)
            }else PlaybackService.instance?.refresh(this)
            if(events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED)){
                handler.removeCallbacks(idleRelease)
                if(!wantsPlay)handler.postDelayed(idleRelease,300000L)
            }
        }
        if(pip&&events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED,Player.EVENT_VIDEO_SIZE_CHANGED))
            runCatching{a.setPictureInPictureParams(pipParams())}
    }
    override fun onAudioSessionIdChanged(audioSessionId:Int){sound.bind(audioSessionId)}
    fun start(which:Int,play:Boolean=true){
        cancelTap()
        gestureOnly=false
        if(which !in queue.indices){hud("End of queue");return}
        endHold()
        val sameLayout=now.audio&&queue[which].audio&&backdrop!=null
        val changeSong=sameLayout&&which!=index
        if(which!=index){remember();clearBackgroundOverride()}
        resetCompatibility(true)
        textureFallback=false
        manualRotation=false;sourceWidth=0
        index=which
        videoAspect=now.displayRatio
        orientation()
        findLyrics()
        if(!now.audio)resetMusicVolume()
        restoreBrightness()
        if(firstSelection){
            firstSelection=false
            if(musicQueue&&a.flag("music.shuffle"))toggleOrder()
        }
        val mode=a.prefs.getInt("decoder",0)
        val route=if(mode==0&&!now.audio)saved(decoderKey(),0) else 0
        cachedDecoder=route==1||route==2
        fallback=when{mode==3||route==2->true;route==1->false;else->null}
        pointA=null;pointB=null
        ending=endMode()
        applyMusic(if(now.audio)MusicEq.read(a.prefs) else null)
        forgetSubtitle()
        subtitlesOff=!a.flag("showSubs",true)||saved("track3",-1)==-2
        if(!now.audio&&!subtitlesOff){
            val type=CaptionType.entries.getOrNull(saved("externalSub",-1))
            if(type!=null){
                val file=subtitleCopy(now)
                if(file.isFile){
                    subtitle=Uri.fromFile(file)
                    captionType=type
                    rememberedSubtitle=true
                }
            }
        }
        applyLanguages()
        audioDelay=saved("audioDelay",0).toLong();subDelay=saved("subDelay",0).toLong()
        subSpeed=saved("subSpeed",1000)
        rate=initialRate()
        ratio=PlaybackRules.initialRatio(if(a.flag("rememberRatio",true))a.prefs.getInt("ratio",0) else 0)
        p.setPlaybackSpeed(rate)
        external=null;chooseExternal=false;zoom=1f
        recoverTracks.clear()
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,subtitlesOff)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,saved("track1",-1)==-2)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,listenOnly).build()
        val resume=if(!now.audio&&a.flag("resume",true))a.resumeAt(now) else 0L
        displayMedia()
        if(full&&!pip)systemBars(!now.audio)
        updateBackground()
        clearCues()
        recoverTracks.addAll(listOf(C.TRACK_TYPE_AUDIO,C.TRACK_TYPE_TEXT))
        load(resume,play)
        refreshQueue?.invoke()
        if(!now.audio&&subtitle==null&&a.flag("autoSubs",true)&&!subtitlesOff)readSubtitle(null)
        if(!sameLayout)relayout()
        deck.reveal();a.renderMini()
        if(changeSong&&full)deck.songChanged()
        if(resume>0)hud("Resumed at "+LibraryRules.clock(resume))
    }
    private fun load(at:Long=position,play:Boolean=compat?.wants?:p.playWhenReady){
        if(stopped||suspendedAt!=null)return
        generation++
        loadedAt=SystemClock.elapsedRealtime();firstFrame=false
        fallback?.let{openCompatibility(at,play,it);return}
        chooseExternal=external!=null
        try{engine.load(now,at,subtitle.takeIf{sidecar==null},captionType,external,audioDelay,subDelay,play,subSpeed)}
        catch(_:Exception){failure("The selected source could not be opened.")}
    }
    private fun displayMedia(){
        val cover=now.audio||listenOnly
        photo.visibility=if(cover)View.VISIBLE else View.GONE
        if(cover){dismissFloating();audioArt()}
        setVisible(audio,cover)
        setVisible(subtitles,!cover)
        if(!cover){
            a.videoTools.apply(screen,now)
            (floating?.getChildAt(0) as? TextureView)?.let{a.videoTools.apply(it,now)}
        }
        refreshOutput()
    }
    private fun showCover(){
        coverTimeout?.let(handler::removeCallbacks)
        (coverArt as? MusicCover)?.onReady=null
        val background=backdrop?:AlbumBackdrop(a){color->
            musicColor=color
            deck.musicTint(color)
        }.also{
            backdrop=it
            audio.removeAllViews()
            audio.addView(it,params())
            artPanel=FrameLayout(a).apply{
                this.background=a.round(Color.TRANSPARENT,14)
                clipToOutline=true
                audio.addView(this)
            }
        }
        val art=checkNotNull(artPanel)
        // Keep the outgoing cover until its replacement has decoded. Rapid skips
        // discard intermediate requests and callbacks before starting another fade.
        val outgoing=(coverArt as? MusicCover)?.takeIf{it.drawable!=null&&it.parent===art}
            ?:art.getChildAt(0)?.takeIf{it is MusicCover&&it.drawable!=null}
        for(i in art.childCount-1 downTo 0){
            val child=art.getChildAt(i)
            child.animate().cancel()
            if(child!==outgoing)art.removeView(child)
        }
        outgoing?.apply{alpha=1f;scaleX=1f;scaleY=1f}
        val placeholder=ImageView(a).apply{
            setImageResource(R.drawable.mark)
            visibility=if(outgoing==null)View.VISIBLE else View.INVISIBLE
        }
        art.addView(placeholder,params(dp(90),dp(90)))
        val incoming=MusicCover(a).apply{contentDescription=now.title}
        coverArt=incoming
        art.addView(incoming,params())
        fun retire(view:View?){
            if(view==null||view.parent!==art)return
            if(!a.moves||!full)art.removeView(view)
            else view.animate().alpha(0f).setDuration(240)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction{art.removeView(view)}.start()
        }
        val missing=Runnable{
            if(coverArt===incoming&&incoming.drawable==null&&!stopped){
                retire(outgoing)
                placeholder.visibility=View.VISIBLE
                background.blend(AlbumColors.fallback(a.musicAccent))
            }
        }
        incoming.onReady={bitmap->
            if(coverArt===incoming&&!stopped&&now.audio){
                handler.removeCallbacks(missing)
                incoming.onReady=null
                retire(outgoing)
                retire(placeholder)
                if(a.moves&&full){
                    incoming.alpha=0f;incoming.scaleX=.977f;incoming.scaleY=.977f
                    incoming.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
                        .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                }
                background.blend(runCatching{AlbumColors.from(bitmap)}.getOrElse{AlbumColors.fallback(a.musicAccent)})
            }
        }
        sizeArt()
        coverTimeout=missing
        handler.postDelayed(missing,380)
        a.thumbnail(incoming,now)
    }
    private fun audioArt(){
        if(now.audio){showCover();return}
        backdrop=null
        audio.removeAllViews()
        audio.setBackgroundColor(a.palette.bg)
        val art=FrameLayout(a).apply{
            setBackgroundColor(if(a.solid)a.palette.panel else 0xFF151519.toInt())
            if(!a.solid){
                addView(CoverBackdrop(a).apply{
                    scaleType=ImageView.ScaleType.CENTER_CROP
                    val r=dp(22).toFloat()
                    setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r,r,android.graphics.Shader.TileMode.CLAMP))
                    a.thumbnail(this,now)
                },params())
                addView(View(a).apply{
                    background=android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(0xA0000000.toInt(),0x26000000,0x68000000))
                },params())
            }
            val placeholder=ImageView(a).apply{setImageResource(R.drawable.mark)}
            addView(placeholder,params(dp(82),dp(82)))
            val image=object:ImageView(a){
                override fun setImageDrawable(d:android.graphics.drawable.Drawable?){
                    super.setImageDrawable(d)
                    placeholder.visibility=if(d==null)View.VISIBLE else View.GONE
                }
                override fun setImageBitmap(b:android.graphics.Bitmap?){
                    super.setImageBitmap(b)
                    if(b!=null&&a.moves){
                        alpha=.2f
                        animate().alpha(1f).setDuration(210).start()
                    }
                }
            }.apply{
                scaleType=ImageView.ScaleType.FIT_CENTER
                contentDescription=now.title
                a.thumbnail(this,now)
            }
            coverArt=image
            addView(image,params())
        }
        artPanel=art;audio.addView(art)
        sizeArt()
    }
    private fun sizeArt(){
        val safe=a.insets
        val side=maxOf(safe.left,safe.right)
        val w=host.width-2*side
        val h=host.height-safe.top-safe.bottom
        if(w<=0||h<=0)return
        if(now.audio){
            val rect=MusicLayout(a,w,h).art
            artPanel?.layoutParams=params(rect.width(),rect.height(),Gravity.TOP or Gravity.LEFT).apply{
                leftMargin=side+rect.left;topMargin=safe.top+rect.top
            }
            return
        }
        val layout=ListenLayout(a,w,h)
        val rect=layout.art
        artPanel?.layoutParams=params(if(layout.wide)rect.width()+side else MATCH,
            if(layout.wide)MATCH else rect.height()+safe.top,Gravity.TOP or Gravity.LEFT)
        // Keep the complete cover below the controls and inside the curved join.
        val gutter=maxOf(dp(10),(layout.radius*.34f).toInt())
        val coverHeight=(if(layout.wide)h else layout.seam)-layout.barHeight-gutter
        coverArt?.layoutParams=params((rect.width()-2*gutter).coerceAtLeast(1),
            coverHeight.coerceAtLeast(1),Gravity.TOP or Gravity.LEFT).apply{
            leftMargin=side+gutter
            topMargin=safe.top+layout.barHeight
        }
    }
    fun remember(){
        if(!stopped&&suspendedAt==null&&!a.flag("incognito")&&(compat!=null||p.currentMediaItem!=null)&&position>0)a.saveTime(now,position,duration)
        lastSave=SystemClock.elapsedRealtime()
    }
    private fun releaseEngine(){
        resetCompatibility(false);sound.close();p.removeListener(this);p.release()
    }
    fun suspendPlayback(){
        if(stopped||suspendedAt!=null)return
        dismissFloating()
        cancelTap();endHold();buffering(false);remember();pausePlayback()
        suspendedTracks=p.trackSelectionParameters
        suspendedLength=duration;suspendedAt=position
        handler.removeCallbacks(progress);handler.removeCallbacks(idleRelease)
        releaseEngine();updateBackground()
    }
    fun foreground(){
        if(stopped)return
        handler.removeCallbacks(idleRelease)
        val at=suspendedAt?:return
        suspendedAt=null
        engine=PlaybackEngine(a,a.prefs.getInt("decoder",0),!now.audio);connect()
        suspendedTracks?.let{p.trackSelectionParameters=it};suspendedTracks=null;applyLanguages()
        load(at,false);updateBackground();handler.post(progress)
    }
    fun toggle(){
        compat?.let{
            when{it.ended->load(0,true);it.wants->it.pause();else->it.play()}
            deck.reveal();return
        }
        if(p.playWhenReady&&p.playbackState!=Player.STATE_ENDED)p.pause()
        else{if(p.playbackState==Player.STATE_ENDED)p.seekTo(0);if(p.playbackState==Player.STATE_IDLE)p.prepare();p.play()}
        deck.reveal()
    }
    fun seek(target:Long){
        compat?.let{
            val time=target.coerceAtLeast(0)
            if(it.ended)load(time,true)else if(!it.seek(time))hud("Seeking unavailable")
            updateEmbedded.run()
            if(embedded!=null)handler.postDelayed(updateEmbedded,150)
            updateSidecar.run()
            deck.update();return
        }
        if(!p.isCurrentMediaItemSeekable){hud("Seeking unavailable");return}
        p.seekTo(target.coerceIn(0,duration.coerceAtLeast(1)));deck.update()
        updateSidecar.run()
    }
    fun hud(msg:String){
        speedReadout.visibility=View.INVISIBLE
        if(hudText.text!=msg)hudText.text=msg
        hudText.visibility=View.VISIBLE;handler.removeCallbacks(clearHud);handler.postDelayed(clearHud,1150)
    }
    fun applyPhoto(){
        host.removeView(photo);photo=a.photoView(true);photo.visibility=if(now.audio||listenOnly)View.VISIBLE else View.GONE;host.addView(photo,0,params())
    }
    fun relayout(){
        if(stopped)return
        fit()
        layoutFloating()
        val i=a.insets
        if(now.audio||listenOnly)sizeArt()
        // Center the controls on the physical display, even with a one-sided camera cutout.
        // A centered FrameLayout child would apply the asymmetric margins a second time.
        val deckParams=params(gravity=Gravity.TOP or Gravity.START)
        if(!pip){
            val side=maxOf(i.left,i.right)
            deckParams.setMargins(side,i.top,side,i.bottom)
        }
        positionBars()
        if(pip||now.audio)hideLevels()
        deck.layoutParams=deckParams
        deck.scheduleLayout()
        styleCaption()
    }
    private val ratios=PlaybackRules.ratios
    private fun chooseRatio(mode:Int){
        ratio=mode
        if(a.flag("rememberRatio",true))a.set("ratio",mode)
        zoom=1f
        fit()
    }
    private fun fit(){
        if(host.width<=0||host.height<=0)return
        val swap=screen.rotation.toInt()%180!=0
        val w=(if(swap)host.height else host.width).toFloat()
        val h=(if(swap)host.width else host.height).toFloat()
        val mode=if(pip)0 else ratio
        val ratio=when(mode){
            3->16f/9
            5->4f/3
            11->21f/9
            else->ar
        }
        val fw=when(mode){
            1->max(w,h*ratio)
            2->min(min(w,h*ratio),sourceWidth.toFloat().takeIf{it>0}?:w)
            else->min(w,h*ratio)
        }*(if(pip)1f else zoom)
        val width=ceil(fw).toInt().coerceAtLeast(1)
        val height=ceil(fw/ratio).toInt().coerceAtLeast(1)
        for(view in listOf(direct,screen)){
            if(view.layoutParams.width!=width||view.layoutParams.height!=height)view.layoutParams=params(width,height)
        }
    }
    override fun onVideoSizeChanged(videoSize:VideoSize){
        videoGeometry(videoSize.width,videoSize.height,videoSize.pixelWidthHeightRatio)
    }
    private fun videoGeometry(width:Int,height:Int,pixel:Float){
        if(width<=0||height<=0||pixel<=0||!pixel.isFinite()||stopped)return
        sourceWidth=width
        videoAspect=width*pixel/height
        orientation();fit();layoutFloating()
    }
    // Track headers arrive before the decoder's first size event, including
    // for files opened directly and older library entries without dimensions.
    private fun matchTrack(tracks:Tracks){
        if(stopped||now.audio||listenOnly||sourceWidth>0||compat!=null)return
        for(group in tracks.groups){
            if(group.type!=C.TRACK_TYPE_VIDEO)continue
            for(i in 0 until group.length){
                if(!group.isTrackSelected(i))continue
                val format=group.getTrackFormat(i)
                if(format.width<=0||format.height<=0)continue
                val pixel=format.pixelWidthHeightRatio.takeIf{it>0&&it.isFinite()}?:1f
                val ratio=format.width*pixel/format.height
                videoAspect=if(abs(format.rotationDegrees%180)==90)1f/ratio else ratio
                orientation();fit()
                return
            }
        }
    }
    override fun onPlaybackStateChanged(playbackState:Int){
        buffering(playbackState==Player.STATE_BUFFERING)
        if(playbackState==Player.STATE_READY)checkSelection()
        if(playbackState==Player.STATE_ENDED){
            endHold()
            if(!a.flag("incognito"))a.saveTime(now,0,duration)
            when{
                sleepAtEnd->{sleepAtEnd=false;pausePlayback();deck.reveal()}
                pointB!=null->{seek(pointA?:0L);playPlayback()}
                ending==2->{seek(0);playPlayback()}
                ending==4->handler.post{if(!stopped&&(compat?.ended?:(p.playbackState==Player.STATE_ENDED)))a.exitPlayer()}
                ending==3&&index==queue.lastIndex->{
                    if(shuffle&&musicQueue&&queue.size>1){
                        // Save nothing against the newly shuffled item, and avoid
                        // repeating the final song at the start of the next cycle.
                        val finished=now
                        queue.shuffle()
                        if(queue.first()===finished)java.util.Collections.swap(queue,0,queue.lastIndex)
                        index=0
                    }else if(shuffle)queue.shuffle()
                    start(0)
                }
                ending in listOf(1,3)&&index<queue.lastIndex->start(index+1)
                else->{pausePlayback();deck.reveal()}
            }
        }
    }
    override fun onIsPlayingChanged(isPlaying:Boolean){
        if(isPlaying&&!stopped)a.startedPlaying(now)
        if(activeSidecar!=null)updateSidecar.run()
        host.keepScreenOn=isPlaying&&full
        floating?.keepScreenOn=isPlaying
        if(!isPlaying)remember()
        deck.update();a.renderMini()
        if(full&&!pip&&!holding&&!gestureOnly)deck.reveal()
    }
    override fun onPlayerError(error:PlaybackException){
        endHold()
        if(!privateQueue&&!a.flag("incognito")){
            val details=engine.diagnostic(error)
            if(!subtitleWorker.isShutdown)subtitleWorker.execute{a.logs.record(error,details)}
        }
        val renderer=(error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererName.orEmpty()
        val audioError=renderer.contains("Audio",true)||error.errorCode in 5001..5004
        if(!now.audio&&!audioError&&bound===direct&&!textureFallback&&
            (error.errorCode==PlaybackException.ERROR_CODE_DECODER_INIT_FAILED||
             error.errorCode==PlaybackException.ERROR_CODE_DECODING_FAILED)){
            textureFallback=true
            refreshOutput()
            p.prepare()
            return
        }
        if((error.errorCode in 4001..4006||error.errorCode in 5001..5004||
                error.errorCode==PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED||
                error.errorCode==PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)&&recover(!audioError&&!now.audio))return
        val reason=when(error.errorCode){
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND->
                "File unavailable. Reconnect the storage device or grant access to the folder again."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED->"The file may be incomplete or damaged."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED->"This container isn't supported. Try a different copy or convert it to MP4."
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED->"Decoding failed on this device. Select a different decoder or check the audio and video tracks."
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED->"The audio output couldn't start. Reconnect your headphones or choose another track."
            else->"Check access to the media and any external tracks."
        }
        failure(reason+"\n\n"+error.errorCodeName)
    }
    private fun failure(detail:String){
        if(stopped)return
        deck.reveal();buffering(false)
        if(!full||pip||!host.isShown){a.popup("Could not play ${now.name}");return}
        a.sheet("Playback failed"){
            put(a.label(detail,14,a.palette.muted).apply{pad(14)})
            put(a.tile("Select decoder",decoderName,R.drawable.ic_cpu){decoder()})
            put(a.tile("Retry without external tracks"){forgetSubtitle();external=null;load(position,true)})
            if(index+1<queue.size)put(a.tile("Play next"){start(index+1)})
            put(a.tile("Return to library"){a.exitPlayer()})
        }
    }
    private val captionColors=listOf(Color.WHITE,Color.YELLOW,0xFF82F5D1.toInt(),0xFFFFAB7A.toInt())
    private fun styleCaption(){
        val system=a.getSystemService(CaptioningManager::class.java)?.takeIf{a.flag("captionSystem",it.isEnabled)}
        val style=system?.userStyle
        caption.textSize=if(pip)10f else a.prefs.getInt("fontSize",18)*(system?.fontScale?:1f)
        caption.setTextColor(style?.takeIf{it.hasForegroundColor()}?.foregroundColor?:captionColors[a.prefs.getInt("captionColor",0)])
        caption.setBackgroundColor(style?.takeIf{it.hasBackgroundColor()}?.backgroundColor?:if(a.flag("captionBox",true))0x99000000.toInt() else Color.TRANSPARENT)
        val family=listOf(Typeface.DEFAULT,Typeface.SERIF,Typeface.MONOSPACE,Typeface.create("sans-serif-condensed",Typeface.NORMAL))
        caption.typeface=style?.typeface?:Typeface.create(family[a.prefs.getInt("captionFamily",0)],if(a.flag("captionBold",true))Typeface.BOLD else Typeface.NORMAL)
        val outline=style?.takeIf{it.hasEdgeType()}?.let{it.edgeType==CaptioningManager.CaptionStyle.EDGE_TYPE_OUTLINE}?:a.flag("captionOutline")
        val color=style?.takeIf{it.hasEdgeColor()}?.edgeColor?:Color.BLACK
        caption.edge=if(outline)color else null
        if(outline||style?.edgeType==CaptioningManager.CaptionStyle.EDGE_TYPE_NONE)caption.setShadowLayer(0f,0f,0f,0)
        else caption.setShadowLayer(4f,0f,1f,color)
        caption.pad(6,2)
        subtitles.refresh(pip)
        if(displayedCues.isNotEmpty()&&styled!=a.flag("embeddedStyles"))showCues(displayedCues)
    }
    private var displayedCues=emptyList<androidx.media3.common.text.Cue>()
    private var styled=false
    private fun clearCues(){
        displayedCues=emptyList()
        subtitles.clear()
    }
    override fun onCues(cueGroup:CueGroup){
        if(compat==null&&activeSidecar==null&&!subtitlesOff)showCues(cueGroup.cues)
    }
    private fun showCues(cues:List<androidx.media3.common.text.Cue>){
        displayedCues=cues
        styled=a.flag("embeddedStyles")
        val lines=android.text.SpannableStringBuilder()
        for(cue in cues)cue.text?.let{text->
            if(lines.isNotEmpty())lines.append('\n')
            lines.append(if(styled)text else text.toString())
        }
        subtitles.show(lines,cues.mapNotNull{it.bitmap})
    }

    private var embedded:EmbeddedCaptions?=null
    private var embeddedId=-1
    private var triedTrack=-1
    private var window:EmbeddedCaptions.Window?=null
    private var reading=false
    private fun stopEmbedded(){
        handler.removeCallbacks(updateEmbedded)
        embedded?.let{reader->
            reader.cancel()
            subtitleWorker.execute{reader.close()}
            if(embeddedId>=0){subtitles.useLocalCaptions(false);clearCues()}
        }
        embedded=null;window=null;embeddedId=-1;triedTrack=-1;reading=false
    }
    private fun checkEmbedded(){
        val native=compat?:return
        if(now.audio||subtitlesOff||native.noSub||activeSidecar!=null||embedded!=null)return
        val id=native.selected(true)?.takeIf{it>=0&&it!=triedTrack}?:return
        val tracks=native.tracks(true)
        val index=tracks.indexOfFirst{it.first==id}
        if(index<0)return
        triedTrack=id
        embedded=EmbeddedCaptions(a.applicationContext,now,index,tracks.size)
        updateEmbedded.run()
    }
    private val updateEmbedded=object:Runnable{
        override fun run(){
            handler.removeCallbacks(this)
            val reader=embedded?:return
            val native=compat?:return
            if(stopped||suspendedAt!=null||subtitlesOff)return
            val time=(position-subDelay)*subSpeed
            val slice=window
            if(!reading&&(slice==null||time.coerceAtLeast(0)<slice.start||time+1_500_000>slice.end)){
                reading=true
                subtitleWorker.execute{
                    val result=runCatching{reader.read(time)}
                    handler.post{
                        if(reader!==embedded||native!==compat||stopped)return@post
                        reading=false
                        val id=triedTrack
                        if(result.isFailure||embeddedId<0&&native.selected(true)!=id){
                            if(embeddedId>=0){native.noSub=false;native.select(true,id)}
                            stopEmbedded();triedTrack=id
                            return@post
                        }
                        window=result.getOrThrow()
                        run()
                    }
                }
            }
            if(slice!=null){
                // Keep native captions until this exact track has produced usable text.
                if(embeddedId<0&&slice.packets.any{p->p.cues.any{!it.text.isNullOrBlank()}}){
                    if(native.selected(true)!=triedTrack){stopEmbedded();return}
                    embeddedId=triedTrack
                    native.noSub=true;native.select(true,-1)
                    subtitles.useLocalCaptions(true)
                }
                if(embeddedId>=0){
                    val cues=slice.at(time)
                    if(cues!=displayedCues)showCues(cues)
                }
            }
            if(isPlaying)handler.postDelayed(this,65)
        }
    }

    // Late-arriving subtitle files follow the active player clock. Replacing the
    // media source here would discard buffered video and restart the decoder.
    private var sidecar:Subtitle?=null
    private var activeSidecar:Subtitle?=null
    private var lastCueIndex=Int.MIN_VALUE
    private val updateSidecar=object:Runnable{
        override fun run(){
            handler.removeCallbacks(this)
            val timeline=activeSidecar?:return
            if(stopped||suspendedAt!=null||subtitlesOff)return
            val timeUs=(position-subDelay)*subSpeed
            val next=timeline.getNextEventTimeIndex(timeUs)
            if(lastCueIndex!=next){
                lastCueIndex=next
                showCues(timeline.getCues(timeUs))
            }
            if(isPlaying&&next>=0){
                val wait=((timeline.getEventTime(next)-timeUs)/(subSpeed*effectiveRate)).toLong()
                handler.postDelayed(this,wait.coerceIn(20L,225L))
            }
        }
    }
    private fun selectSidecar(timeline:Subtitle?){
        if(timeline!=null)stopEmbedded()
        if(activeSidecar!==timeline)clearCues()
        activeSidecar=timeline
        lastCueIndex=Int.MIN_VALUE
        subtitles.useLocalCaptions(timeline!=null)
        updateSidecar.run()
    }
    private fun prepareSidecar(native:CompatibilityPlayback?,uri:Uri,automatic:Boolean=false){
        val token=subtitleRequest
        val type=captionType
        subtitleWorker.execute{
            val parsed=runCatching{
                val bytes=java.io.File(checkNotNull(uri.path)).readBytes()
                val format=Format.Builder().setSampleMimeType(type.mime()).build()
                DefaultSubtitleParserFactory().create(format).parseToLegacySubtitle(bytes,0,bytes.size)
                    .takeIf{it.eventTimeCount>0}
            }.getOrNull()
            handler.post{
                if(stopped||suspendedAt!=null||compat!==native||subtitleRequest!=token||subtitle!=uri)return@post
                sidecar=parsed
                if(subtitlesOff||(automatic&&saved("track3",-1)>=0))return@post
                if(parsed!=null){
                    native?.noSub=true
                    native?.select(true,-1)
                    selectSidecar(parsed)
                }else if(native!=null){
                    selectSidecar(null)
                    if(!native.attachCaption(uri))hud("Track unavailable")
                }else{
                    // Preserve Media3's own parser for files the standalone reader rejects.
                    load(position,wantsPlay)
                }
            }
        }
    }
    override fun onTracksChanged(tracks:Tracks){
        matchTrack(tracks)
        if(now.audio){
            lyricTrack=null
            for(group in tracks.groups)for(i in 0 until group.length){
                val format=group.getTrackFormat(i)
                if(songLyrics.isEmpty()&&group.type==C.TRACK_TYPE_AUDIO)
                    songLyrics=Lyrics.metadata(format.metadata)
                if(group.type==C.TRACK_TYPE_TEXT&&group.isTrackSupported(i)&&
                    format.sampleMimeType !in listOf(MimeTypes.APPLICATION_PGS,MimeTypes.APPLICATION_DVBSUBS)&&
                    (lyricTrack==null||group.isTrackSelected(i)))lyricTrack=group to i
            }
            deck.update()
        }
        for(type in recoverTracks.toList()){
            val choices=tracks.groups.filter{it.type==type}.flatMap{group->(0 until group.length).map{group to it}}
            if(choices.isEmpty())continue
            recoverTracks.remove(type)
            if(type==C.TRACK_TYPE_TEXT&&subtitlesOff)continue
            choices.getOrNull(saved("track$type",-1))?.let{(group,i)->if(group.isTrackSupported(i))select(group,i,false)}
        }
        if(tracks.groups.isNotEmpty())checkSelection()
        if(!chooseExternal)return
        val groups=tracks.groups.filter{it.type==C.TRACK_TYPE_AUDIO}
        val extra=groups.lastOrNull()?:return
        if(extra.mediaTrackGroup.id.startsWith("1:")||groups.size>1){
            chooseExternal=false;select(extra,0)
        }
    }
    private fun select(group:Tracks.Group,i:Int,persist:Boolean=true){
        if(group.type==C.TRACK_TYPE_TEXT){
            subtitlesOff=false
            selectSidecar(null)
        }
        if(persist){
            val prior=p.currentTracks.groups.filter{it.type==group.type}.takeWhile{it!=group}.sumOf{it.length}
            save("track${group.type}",prior+i)
        }
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(group.type,false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,i)).build()
    }
    private fun subtitleCopy(item:Entry)=java.io.File(a.noBackupFilesDir,
        "captions-"+java.util.UUID.nameUUIDFromBytes(item.uri.toByteArray())+".txt")
    private fun unlinkSubtitle(){
        val file=subtitleCopy(now)
        if(rememberKey("externalSub")){
            save("externalSub",-1)
            subtitleWorker.execute{file.delete()}
        }
        forgetSubtitle()
        applyLanguages()
    }
    private fun forgetSubtitle(){
        if(activeSidecar!=null)selectSidecar(null)
        sidecar=null
        rememberedSubtitle=false
        subtitleRequest++;prepared?.file?.delete();prepared=null;subtitle=null
    }
    private fun readSubtitle(selected:Captions.Source?){
        val token=++subtitleRequest
        val item=now
        val keep=selected!=null&&rememberKey("externalSub")
        val encoding=a.prefs.getInt("subEncoding",0)
        val fps=p.videoFormat?.frameRate?:25f
        val ctx=a.applicationContext
        subtitleWorker.execute{
            val result=runCatching{
                val source=selected?:Captions.sibling(ctx.contentResolver,item)?:return@execute
                Captions.prepare(ctx,source,encoding,fps).also{ready->
                    if(keep){
                        // Keep a normalized private copy even if the picker grants temporary access.
                        val target=android.util.AtomicFile(subtitleCopy(item))
                        val out=target.startWrite()
                        try{
                            ready.file.inputStream().use{it.copyTo(out)}
                            target.finishWrite(out)
                        }catch(error:Exception){target.failWrite(out);throw error}
                    }
                }
            }
            a.runOnUiThread{
                if(stopped||token!=subtitleRequest){result.getOrNull()?.file?.delete();return@runOnUiThread}
                result.onSuccess{ready->
                    forgetSubtitle();prepared=ready
                    subtitle=Uri.fromFile(ready.file);captionType=ready.source.type
                    if(selected!=null){
                        subtitlesOff=false
                        save("track3",-1)
                        if(keep)save("externalSub",captionType.ordinal)
                        rememberedSubtitle=true
                        applyLanguages()
                    }
                    if(suspendedAt==null){
                        if(selected!=null)p.trackSelectionParameters=p.trackSelectionParameters.buildUpon()
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,false).build()
                        prepareSidecar(compat,checkNotNull(subtitle),automatic=selected==null)
                        if(selected!=null)hud("Subtitles · ${ready.encoding}")
                    }
                }.onFailure{
                    if(selected!=null)a.popup(if(it is IllegalArgumentException)it.message?:"Invalid subtitles" else "Can't read this subtitle file")
                }
            }
        }
    }
    fun attach(uri:Uri,sub:Boolean,format:CaptionType=CaptionType.SRT){
        if(stopped)return
        if(sub){readSubtitle(Captions.Source(uri,format));return}
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,false).build()
        external=uri;load(position,true)
    }
    private fun dismissFloating(){
        val window=floating?:return
        floating=null
        if(!stopped&&suspendedAt==null)refreshOutput()
        a.root.removeView(window)
    }
    private fun layoutFloating(){
        val window=floating?:return
        val safeWidth=(a.root.width-a.insets.left-a.insets.right-dp(16)).coerceAtLeast(1)
        val safeHeight=(a.root.height-a.insets.top-a.insets.bottom-dp(16)).coerceAtLeast(1)
        val w=minOf(dp(246),safeWidth,(min(dp(230),safeHeight)*ar).toInt()).coerceAtLeast(1)
        val h=(w/ar).toInt().coerceIn(1,safeHeight)
        val lp=window.layoutParams as FrameLayout.LayoutParams
        lp.width=w;lp.height=h
        lp.leftMargin=lp.leftMargin.coerceIn(a.insets.left,a.insets.left+safeWidth-w+dp(8))
        lp.topMargin=lp.topMargin.coerceIn(a.insets.top,a.insets.top+safeHeight-h+dp(8))
        window.layoutParams=lp
    }
    private fun floatingVideo(){
        if(floating!=null||stopped)return
        minimize(floatingVideo=true)
        val video=TextureView(a)
        val window=FrameLayout(a).apply{
            background=a.round(Color.BLACK,16);clipToOutline=true;elevation=dp(8).toFloat()
            keepScreenOn=isPlaying
            addView(video,params())
            addView(a.glyph(R.drawable.ic_maximize,"Expand video",Color.WHITE){expand()}.apply{
                background=a.round(0x88000000.toInt(),28)
            },params(dp(46),dp(46),Gravity.TOP or Gravity.START))
            addView(a.glyph(R.drawable.ic_x,"Hide floating video",Color.WHITE){dismissFloating()}.apply{
                background=a.round(0x88000000.toInt(),28)
            },params(dp(46),dp(46),Gravity.TOP or Gravity.END))
            contentDescription="Floating video. Tap to play or pause, drag to move."
            click{toggle()}
            var x=0f;var y=0f;var moved=false
            setOnTouchListener{v,event->
                val lp=v.layoutParams as FrameLayout.LayoutParams
                when(event.actionMasked){
                    MotionEvent.ACTION_DOWN->{x=event.rawX-lp.leftMargin;y=event.rawY-lp.topMargin;moved=false}
                    MotionEvent.ACTION_MOVE->{
                        val left=(event.rawX-x).toInt();val top=(event.rawY-y).toInt()
                        if(moved||abs(left-lp.leftMargin)+abs(top-lp.topMargin)>dp(6)){
                            moved=true;lp.leftMargin=left;lp.topMargin=top;layoutFloating()
                        }
                    }
                    MotionEvent.ACTION_UP->if(!moved)v.performClick()
                }
                true
            }
        }
        floating=window
        a.root.addView(window,params(1,1,Gravity.TOP or Gravity.LEFT).apply{
            leftMargin=a.root.width;topMargin=a.insets.top+dp(74)
        })
        layoutFloating();a.videoTools.apply(video,now)
        refreshOutput()
    }
    fun expand(){
        dismissFloating()
        resetSlide()
        full=true;host.visibility=View.VISIBLE;host.keepScreenOn=isPlaying
        restoreBrightness()
        orientation();systemBars(!now.audio);deck.reveal();relayout();a.renderMini()
        if(now.audio&&motion()){
            a.showLibraryUnderPlayer(true)
            host.translationY=host.height.toFloat()
            settleSlide()
        }
    }
    private fun systemBars(hide:Boolean){
        val control=a.window.insetsController?:return
        control.systemBarsBehavior=WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if(hide)control.hide(WindowInsets.Type.systemBars())else control.show(WindowInsets.Type.systemBars())
        if(full&&now.audio)control.setSystemBarsAppearance(0,WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
        else if(!hide)a.updateSystemBars()
    }
    private fun minimize(floatingVideo:Boolean=false){
        if(privateQueue){a.exitPlayer();return}
        cancelTap();endHold()
        if(!now.audio&&!floatingVideo)pausePlayback()
        resetSlide()
        hideLevels();full=false;host.visibility=View.GONE;host.keepScreenOn=false
        systemBars(false);brightness(-1f);remember();a.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        a.playerMinimized()
    }
    fun back(){
        when{deck.editing->deck.cancel();deck.locked->deck.lock();else->minimize()}
    }
    fun pipChanged(enabled:Boolean){
        cancelTap();endHold();pip=enabled
        if(enabled)deck.visibility=View.GONE else expand()
        relayout()
    }
    fun close(){
        resetSlide()
        if(stopped)return
        endHold();remember();stopped=true;hideMusicVolume()
        runCatching{a.contentResolver.unregisterContentObserver(volumeObserver)}
        handler.removeCallbacksAndMessages(null);deck.stop();dismissFloating()
        updateBackground()
        if(PlaybackActions.active.get()===this)PlaybackActions.active.clear()
        if(suspendedAt==null)releaseEngine()
        subtitleWorker.shutdown();forgetSubtitle()
        a.root.removeView(host)
        a.updateSystemBars()
        a.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        brightness(-1f);systemBars(false)
    }
    private fun brightness(value:Float){val params=a.window.attributes;params.screenBrightness=value;a.window.attributes=params}
    private fun applyGain(){
        val boost=max(100,level)
        engine.gain.multiplier=boost/100f
        p.volume=if(playerMuted)0f else 1f
        compat?.gain=if(playerMuted)0 else boost
    }
    private var musicPanel:MusicVolume?=null
    val muted get()=playerMuted
    fun hideMusicVolume(){musicPanel?.dismiss()}
    fun resetMusicVolume(){hideMusicVolume();musicPanel=null}
    fun showMusicVolume(){
        if(!now.audio||stopped||suspendedAt!=null)return
        readVolume()
        (musicPanel?:MusicVolume(a,this).also{musicPanel=it}).show()
    }
    fun setMusicVolume(value:Int){
        if(!now.audio||stopped)return
        if(playerMuted&&value>0){playerMuted=false;applyGain()}
        volume(value)
    }
    fun musicVolumeKey(event:KeyEvent):Boolean{
        if(stopped||!now.audio||suspendedAt!=null||pip||mixer.isVolumeFixed)return false
        val direction=when(event.keyCode){
            KeyEvent.KEYCODE_VOLUME_UP->android.media.AudioManager.ADJUST_RAISE
            KeyEvent.KEYCODE_VOLUME_DOWN->android.media.AudioManager.ADJUST_LOWER
            KeyEvent.KEYCODE_VOLUME_MUTE->android.media.AudioManager.ADJUST_TOGGLE_MUTE
            else->return false
        }
        if(event.action!=KeyEvent.ACTION_DOWN)return true
        if(direction==android.media.AudioManager.ADJUST_TOGGLE_MUTE){
            if(event.repeatCount==0){playerMuted=!playerMuted;applyGain()}
        }else{
            if(playerMuted&&direction>0){playerMuted=false;applyGain()}
            // Never enter boost from a hardware key. Reduce an explicit boost first.
            if(level>100){
                if(direction<0)volume(level-7)
            }else try{mixer.adjustStreamVolume(stream,direction,0)}
            catch(_:SecurityException){return false}
        }
        showMusicVolume()
        return true
    }
    private fun readVolume(){
        val max=mixer.getStreamMaxVolume(stream).coerceAtLeast(1)
        val value=mixer.getStreamVolume(stream)
        val current=if(value==max&&level>100)level else (value*100f/max).roundToInt()
        if(level==current)return
        level=current
        musicPanel?.update()
        applyGain()
        deck.update()
    }
    private fun volume(value:Int){
        val max=mixer.getStreamMaxVolume(stream).coerceAtLeast(1)
        val goal=(value.coerceIn(0,100)*max/100f).roundToInt()
        val previous=level
        if(mixer.isVolumeFixed){
            if(gesture!=2)hud("Volume controlled by this device")
            return
        }
        if(goal!=mixer.getStreamVolume(stream)){
            try{mixer.setStreamVolume(stream,goal,0)}
            catch(_:SecurityException){
                if(gesture!=2)hud("Use your device volume keys")
                return
            }
        }
        val actual=mixer.getStreamVolume(stream)
        level=if(actual==max&&value>100)100+((value-100)/7f).roundToInt().coerceIn(0,14)*7 else (100f*actual/max).roundToInt()
        if(previous<100&&level>=100)host.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if(previous!=level){applyGain();deck.update()}
    }
    private fun swipeLevel(value:Int,right:Boolean){
        handler.removeCallbacks(clearLevels)
        if(right){lightBar.hide();volumeBar.display(value)}
        else{volumeBar.hide();lightBar.display(value)}
    }
    private fun number(value:String,timeout:Long){
        handler.removeCallbacks(clearSpeed)
        if(hudText.visibility==View.VISIBLE)hudText.visibility=View.INVISIBLE
        speedReadout.animate().cancel()
        speedReadout.translationX=0f
        if(speedReadout.text!=value)speedReadout.text=value
        speedReadout.alpha=1f
        speedReadout.visibility=View.VISIBLE
        if(timeout>0)handler.postDelayed(clearSpeed,timeout)
    }
    private fun finishVertical(){
        if(gesture==2){
            handler.removeCallbacks(clearLevels)
            handler.postDelayed(clearLevels,if(motion())845L else 1000L)
        }
    }
    private var temporary=1f
    private var gestureOnly=false
    private var holding=false
    private var previousPlay=false
    private var holdX=0f
    private var holdBase=200
    private var holdStep=0
    // Both hold gestures use 10 dp per 0.05× step, so a 100 dp drag changes speed by 0.5×.
    private val stepWidth=dp(10).coerceAtLeast(1).toFloat()
    private var sx=0f;private var sy=0f
    private var originalLevel=100;private var originalBrightness=.5f
    private var from=0L;private var target=0L
    private var lastSlide=-1
    private fun directional(value:String,direction:Int)=when{
        direction>0->"↑ $value"
        direction<0->"↓ $value"
        else->value
    }
    private var gesture=0
    private var tapped=0L
    private var tapZone=-1
    private val tapAction=Runnable{
        tapZone=-1
        if(full&&!pip&&!holding&&!stopped&&!now.audio)deck.hide()
    }
    fun cancelTap(){
        handler.removeCallbacks(tapAction)
        tapZone=-1
    }
    private val waitHold=Runnable{beginHold(sx)}
    private var pendingRate=0f
    private val applyDrag=Runnable{
        if(holding&&pendingRate!=temporary){
            temporary=pendingRate
            if(compat==null)engine.performance.adjusted(temporary)
            setSpeed(temporary)
        }
    }
    val selectedHoldRate get()=a.holdSpeed/100f
    private fun beginHold(x:Float,fromButton:Boolean=false){
        if(now.audio||holding||stopped||suspendedAt!=null||pip||deck.locked)return
        gestureOnly=true;holding=true;previousPlay=wantsPlay;holdX=x;holdStep=0;tapZone=-1
        handler.removeCallbacks(tapAction)
        holdBase=a.holdSpeed
        temporary=PlaybackRules.holdRate(holdBase,0)
        pendingRate=temporary
        if(compat==null)engine.performance.begin(engine,temporary)
        if(temporary!=rate)setSpeed(temporary,true)
        if(!previousPlay)playPlayback()
        deck.hideForHold(fromButton)
        showSpeed(temporary,rate)
    }
    private fun speedAt(x:Float){
        if(!holding)return
        val steps=(x-holdX)/stepWidth
        // Leave a dead band around the last step so small finger movements don't retime audio.
        if(abs(steps-holdStep)<.78f)return
        holdStep=steps.roundToInt().coerceIn((50-holdBase)/5,(400-holdBase)/5)
        val temp=PlaybackRules.holdRate(holdBase,holdStep)
        if(temp==pendingRate)return
        val previous=pendingRate
        pendingRate=temp
        // Allow at most one retiming per 48 ms while dragging. Both edges stay immediate.
        if(!handler.hasCallbacks(applyDrag))handler.postDelayed(applyDrag,48)
        showSpeed(temp,previous)
    }
    private fun showSpeed(value:Float,previous:Float)=number(directional(speedText(value),value.compareTo(previous)),if(motion())845 else 1000)
    private fun endHold(commit:Boolean=false){
        handler.removeCallbacks(waitHold)
        if(!holding)return
        handler.removeCallbacks(applyDrag)
        holding=false
        if(compat==null)engine.performance.finish(engine)
        if(temporary!=rate)setSpeed(rate,false)
        if(!previousPlay)pausePlayback()
        if(commit&&holdStep!=0){
            a.set("holdRate",(pendingRate*100).roundToInt())
            deck.updateHoldButton()
        }
        deck.finishHold()
        // Let the chosen speed fade on its original timer without flashing the base rate.
        if(!commit){handler.removeCallbacks(clearSpeed);speedReadout.visibility=View.INVISIBLE}
    }
    fun cancelHold(){cancelTap();endHold()}
    fun speedText(value:Float)=value.toString().removeSuffix(".0")+"×"
    fun holdTouch(v:View){
        v.setOnTouchListener{_,e->
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{v.parent?.requestDisallowInterceptTouchEvent(true);beginHold(e.rawX,true)}
                MotionEvent.ACTION_MOVE->speedAt(e.rawX)
                MotionEvent.ACTION_UP->{speedAt(e.rawX);endHold(true);v.parent?.requestDisallowInterceptTouchEvent(false)}
                MotionEvent.ACTION_POINTER_DOWN,MotionEvent.ACTION_CANCEL->{endHold();v.parent?.requestDisallowInterceptTouchEvent(false)}
            };true
        }
    }
    private val pinch=ScaleGestureDetector(a,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScale(detector:ScaleGestureDetector):Boolean{
            gesture=3;endHold();zoom=(zoom*detector.scaleFactor).coerceIn(.5f,3f);fit();hud("Zoom ${(zoom*100).toInt()}%");return true
        }
    }).apply{isQuickScaleEnabled=false}
    private fun motion()=!a.flag("reduceMotion")&&android.animation.ValueAnimator.areAnimatorsEnabled()
    private var sliding=false
    private fun resetSlide(){
        host.animate().cancel();host.translationY=0f
        if(sliding||draggingPlayer)a.showLibraryUnderPlayer(false)
        draggingPlayer=false
        sliding=false
    }
    private var draggingPlayer=false
    private fun settleSlide(){
        sliding=true
        host.animate().translationY(0f).setDuration(235)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction{sliding=false;draggingPlayer=false;a.showLibraryUnderPlayer(false)}.start()
    }
    private fun musicSwipe(e:MotionEvent):Boolean{
        if(sliding)return true
        val dx=e.x-sx
        val dy=e.rawY-sy
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{resetSlide();sx=e.x;sy=e.rawY;gesture=0}
            MotionEvent.ACTION_MOVE->{
                // Lock the axis only for a clear direction. A diagonal track swipe
                // must never drag the background, controls or cover along with it.
                if(gesture==0&&max(abs(dx),abs(dy))>dp(10)){
                    if(abs(dx)>abs(dy)*1.2f)gesture=1
                    else if(abs(dy)>abs(dx)*1.5f)gesture=2
                }
                if(gesture==2&&!privateQueue&&motion()&&(dy>dp(10)||draggingPlayer)){
                    if(!draggingPlayer){draggingPlayer=true;a.showLibraryUnderPlayer(true)}
                    host.translationY=((dy-dp(10))*.85f).coerceIn(0f,host.height.toFloat())
                }
            }
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->{
                if(draggingPlayer)settleSlide()else resetSlide()
                gesture=3
            }
            MotionEvent.ACTION_UP->{
                if(gesture==2&&dy< -dp(64)&&-dy>abs(dx)*1.3f){resetSlide();queuePanel();return true}
                val down=gesture==2&&dy>dp(72)&&dy>abs(dx)*1.3f
                val step=if(gesture==1&&abs(dx)>dp(54)&&abs(dx)>abs(dy))if(dx<0)1 else -1 else 0
                val target=if(ending==3)(index+step+queue.size)%queue.size else index+step
                if(down){
                    if(!motion()||privateQueue){minimize();return true}
                    a.showLibraryUnderPlayer(true)
                    sliding=true
                    val remaining=1f-host.translationY/host.height.coerceAtLeast(1)
                    host.animate().translationY(host.height.toFloat()).setDuration((210*remaining).toLong().coerceAtLeast(85))
                        .setInterpolator(android.view.animation.DecelerateInterpolator())
                        .withEndAction{if(!stopped)minimize()}.start()
                }else if(step!=0&&target in queue.indices&&target!=index){
                    val play=wantsPlay
                    resetSlide();start(target,play)
                }else if(draggingPlayer)settleSlide() else resetSlide()
            }
        }
        return true
    }
    private var edgeTouch=false
    private fun handle(e:MotionEvent):Boolean{
        if(deck.editing||deck.locked||pip){endHold();return true}
        if(e.actionMasked==MotionEvent.ACTION_DOWN){
            val margin=if(a.flag("edgeSafe",true))host.rootWindowInsets?.getInsets(WindowInsets.Type.systemGestures()) else null
            edgeTouch=margin!=null&&(e.x<margin.left||e.x>host.width-margin.right||e.y>host.height-margin.bottom)
            if(edgeTouch){cancelTap();endHold()}
        }
        // Ignore the entire edge stream locally. Declining DOWN would dispatch
        // through to a sibling such as the library settings button or the dock.
        if(edgeTouch)return true
        if(now.audio)return musicSwipe(e)
        pinch.onTouchEvent(e)
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                endHold();lastSlide=-1
                sx=e.x;sy=e.y;gesture=0
                handler.removeCallbacks(tapAction)
                if(a.flag("hold",true))handler.postDelayed(waitHold,210)
            }
            MotionEvent.ACTION_POINTER_DOWN->{cancelTap();finishVertical();endHold();gesture=3}
            MotionEvent.ACTION_MOVE->{
                val dx=e.x-sx;val dy=sy-e.y
                if(holding){speedAt(e.x);return true}
                if(gesture==0&&max(abs(dx),abs(dy))>dp(9)){
                    cancelTap()
                    handler.removeCallbacks(waitHold)
                    val horizontal=abs(dx)>abs(dy)
                    val pref=if(horizontal)"seekSwipe" else if(sx>host.width/2)"volumeSwipe" else "brightnessSwipe"
                    gesture=if(!a.flag(pref,a.flag("swipe",true)))3 else if(horizontal)1 else 2
                    if(gesture==1)from=position
                    if(gesture==2){
                        if(sx>host.width/2)originalLevel=level else originalBrightness=brightnessLevel()
                        gestureOnly=true;deck.hide()
                    }
                }
                when(gesture){
                    1->{
                        // Keep millisecond precision for release, redraw only when the clock changes.
                        target=(from+dx/host.width.coerceAtLeast(1)*min(180000L,duration)).toLong().coerceIn(0,duration)
                        val seconds=(target/1000).toInt()
                        if(seconds!=lastSlide||hudText.visibility!=View.VISIBLE){
                            lastSlide=seconds
                            hud(LibraryRules.clock(target))
                        }
                    }
                    2->{
                        val travel=sign(dy)*(abs(dy)-dp(9)).coerceAtLeast(0f)/host.height.coerceAtLeast(1)
                        val right=sx>host.width/2
                        val next=if(right)PlaybackRules.volumeSwipe(originalLevel,travel)
                            else ((originalBrightness+travel*.76f)*100).roundToInt().coerceIn(2,100)
                        if(next!=lastSlide){
                            lastSlide=next
                            if(right)volume(next)else{
                                brightness(next/100f)
                                if(a.flag("rememberBrightness"))a.set("videoBrightness",next)
                            }
                            swipeLevel(if(right)level else next,right)
                        }
                    }
                }
            }
            MotionEvent.ACTION_CANCEL->{cancelTap();finishVertical();gesture=3;endHold()}
            MotionEvent.ACTION_UP->{
                handler.removeCallbacks(waitHold)
                if(holding){speedAt(e.x);endHold(true);return true}
                if(gesture==2){finishVertical();gesture=3;return true}
                if(gesture==1&&target!=position)seek(target)
                if(gesture==0){
                    val t=e.eventTime
                    val zone=(3*sx/host.width.coerceAtLeast(1)).toInt().coerceIn(0,2)
                    gestureOnly=false
                    if(zone==tapZone&&t-tapped in 0L..269L&&(zone==1||a.flag("skip",true))){
                        cancelTap()
                        if(zone==1)toggle()else{
                            val skip=a.skipSeconds*(if(zone==2)1000L else -1000L)
                            seek(position+skip);hud((if(skip>0)"+" else "−")+a.skipSeconds+" s")
                            deck.reveal()
                        }
                    }else{
                        tapZone=zone;tapped=t
                        // Only hiding needs to wait for a possible second tap.
                        if(deck.controlsVisible)handler.postDelayed(tapAction,270)
                        else{hideLevels();deck.reveal()}
                    }
                }
            }
        }
        return true
    }
    fun command(k:Key){
        gestureOnly=false
        when(k){
            Key.MUTE->{playerMuted=!playerMuted;applyGain();hud(if(playerMuted)"Muted" else "Sound on")}
            Key.SHUFFLE->{shuffleQueue();if(!now.audio)hud(if(shuffle)"Shuffle on" else "Shuffle off")}
            Key.BACKGROUND->if(canBackground){
                if(backgroundKey=="background"&&!a.flag("rememberBackground",true))videoBackgroundOverride=!background
                else{if(backgroundKey=="background")clearBackgroundOverride();a.set(backgroundKey,!background)}
                updateBackground()
                hud(if(background)"Background play on" else "Background play off")
            }
            Key.MIRROR->{a.videoTools.toggleMirror(screen,now);refreshOutput()}
            Key.EFFECTS->if(now.audio)a.musicEqualizer() else if(compat==null)sound.show(p.audioSessionId,engine.gain)
            Key.SLEEP->sleepTimer()
            Key.STILL->if(privateQueue)hud("Restore this file first")else a.exports.still(now,position)
            Key.REPEAT->repeatPanel()
            Key.LISTEN->toggleListenOnly()
            Key.MIN->minimize()
            Key.MORE->more()
            Key.AUDIO->tracks(false)
            Key.SUB->tracks(true)
            Key.QUEUE->queuePanel()
            Key.PLAY->toggle()
            Key.PREV->if(index>0)start(index-1,!now.audio||wantsPlay)else if(now.audio&&ending==3)start(queue.lastIndex,wantsPlay)else seek(0)
            Key.NEXT->start(if(index==queue.lastIndex&&ending==3)0 else index+1,!now.audio||wantsPlay)
            Key.LOCK->deck.lock()
            Key.ROTATE->{manualRotation=true;a.requestedOrientation=if(host.width>host.height)ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE}
            Key.PIP->if(!privateQueue&&!listenOnly&&!now.audio&&a.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)){
                runCatching{check(a.enterPictureInPictureMode(pipParams()))}
                    .onFailure{hud("Picture in picture unavailable")}
            }else hud("Picture in picture unavailable")
            Key.RATIO->{
                chooseRatio(PlaybackRules.nextRatio(ratio));hud(ratios.getValue(ratio))
            }
            Key.DECODER->decoder()
            Key.HOLD->a.playbackPrefs()
            Key.RATE->a.speedPicker("Playback speed",(rate*100).roundToInt()){
                save("speed",it);rate=it/100f;setSpeed(rate);deck.update()
            }
            Key.LEVEL->a.sheet("Volume · $level%"){
                val text=a.label("Media volume · $level%",16,a.accent).apply{pad(12)}
                put(text)
                put(a.slider(level,198){volume(it);text.text=if(level>100)"Player boost · $level%" else "Media volume · $level%"})
                put(a.label("Up to 100% changes Android media volume. Boost increases in steps of 7% up to 198%. Boost resets on close.",14,a.palette.muted).apply{pad(12)})
                put(a.tile("Remove boost"){volume(minOf(level,100))})
            }
            Key.MARK->if(privateQueue)hud("Bookmarks are off in Private")else marks()
            Key.INFO->if(privateQueue)info()else a.exports.details(now)
        }
    }
    private fun frame(direction:Int){
        val video=p.videoFormat
        if(video==null||!p.isCurrentMediaItemSeekable){hud("No seekable video");return}
        p.pause()
        val fps=video.frameRate.takeIf{it in 1f..480f}?:30f
        p.setSeekParameters(SeekParameters.EXACT)
        val frame=(position*fps/1000.0).roundToLong()+direction
        seek((frame*1000.0/fps).roundToLong())
        configureEngine()
        hud("${position} ms · ${fps} fps")
    }
    private fun framePanel(){
        p.pause()
        a.sheet("Frame step"){
            val stamp=a.label("${position} ms",16,a.accent,true).apply{pad(12)}
            put(stamp)
            put(a.row().apply{
                for(dir in listOf(-1,1))put(a.pill(if(dir<0)"Previous frame" else "Next frame"){
                    frame(dir);stamp.text="${position} ms"
                },0,WRAP,1f)
            })
            put(a.label("Uses the video frame rate, or 30 fps when unknown. Variable-rate video may skip or repeat frames.",14,a.palette.muted).apply{pad(12)})
        }
    }
    val isShuffled get()=shuffle
    fun shuffleQueue(){
        toggleOrder()
        if(musicQueue)a.set("music.shuffle",shuffle)
        deck.update()
    }
    private fun toggleOrder(){
        val current=now
        if(!shuffle){
            shuffled.clear();shuffled.addAll(queue)
            queue.removeAt(index);queue.shuffle();queue.add(0,current);index=0
        }else{
            val order=shuffled.withIndex().associate{it.value.uri to it.index}
            queue.sortBy{order[it.uri]?:Int.MAX_VALUE}
            index=queue.indexOfFirst{it===current}.coerceAtLeast(0)
            shuffled.clear()
        }
        shuffle=!shuffle
    }
    private fun repeatPanel(){
        a.sheet(if(now.audio)"Repeat & loop" else "Queue & repeat"){
            if(now.audio){
                for((mode,label) in listOf(1 to "Play next",2 to "Repeat one",3 to "Loop queue",0 to "Stop after this song",4 to "Close player")){
                    put(a.tile(label,selected=ending==mode&&pointA==null){
                        ending=mode;a.set("music.endMode",mode)
                        pointA=null;pointB=null;deck.update()
                    })
                }
            }else put(a.tile("When playback ends",endNames[ending],R.drawable.ic_listordered){
                a.options("When playback ends",endNames,ending){
                    ending=it;a.set("endMode",it);a.set("autoNext",it==1||it==3)
                }
            })
            put(a.tile("Shuffle queue",if(shuffle)"On" else "Off",selected=shuffle){shuffleQueue();repeatPanel()})
            put(a.tile("Set loop start A",LibraryRules.clock(position)){
                pointA=position;pointB=null;deck.update();hud("A · "+LibraryRules.clock(position))
            })
            pointA?.let{start->
                put(a.tile("Set loop end B","A · "+LibraryRules.clock(start)){
                    if(position-start<250)hud("Set B at least ¼ second after A")
                    else{pointB=position;seek(start);playPlayback();deck.update();hud("A–B loop")}
                })
                put(a.tile("Clear A–B loop",pointB?.let{"B · "+LibraryRules.clock(it)}?:"Waiting for B"){pointA=null;pointB=null;deck.update()})
            }
            if(now.audio)return@sheet
            put(a.onOff("Fast keyframe seeking","fastSeek"){configureEngine();repeatPanel()})
            put(a.onOff("Match display frame rate when seamless","matchFps",true){configureEngine();repeatPanel()})
            put(a.onOff("Ignore gestures at screen edges","edgeSafe",true){repeatPanel()})
            put(a.tile("Screen orientation",orientations[a.orientationMode]){
                a.options("Screen orientation",orientations,a.orientationMode){
                    a.set("orientationMode",it);manualRotation=false;orientation()
                }
            })
        }
    }
    private fun sleepLabel()=when{
        sleepAtEnd->"End of this file"
        sleepUntil>0->LibraryRules.clock(sleepUntil-SystemClock.elapsedRealtime())+" left"
        else->"Off"
    }
    fun sleepTimer(){
        a.sheet("Sleep timer"){
            put(a.tile("Off",selected=sleepUntil==0L&&!sleepAtEnd){sleepUntil=0;sleepAtEnd=false})
            put(a.tile("End of this file",selected=sleepAtEnd){sleepUntil=0;sleepAtEnd=true})
            for(minutes in listOf(5,10,15,20,30,45,60,90,120))put(a.tile("$minutes minutes"){
                sleepAtEnd=false;sleepUntil=SystemClock.elapsedRealtime()+minutes*60000L
                hud("Pause in $minutes min")
            })
        }
    }
    val canUseEffects get()=compat==null
    val canListenOnly get()=canUseEffects&&!now.audio
    val canBackground get()=!privateQueue
    private fun toggleListenOnly(){
        if(!canListenOnly)return
        listenOnly=!listenOnly
        p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO,listenOnly).build()
        displayMedia();updateBackground()
    }
    private fun more(){
        a.sheet("Playback"){
            if(!now.audio)put(a.tile("Quick tools","Choose shortcuts for this orientation",R.drawable.ic_slidershorizontal){deck.quickTools()})
            put(a.tile("Queue & repeat",endNames[ending]+(if(shuffle)" · Shuffle" else "")+(if(pointA!=null)" · A–B" else ""),R.drawable.ic_listordered){repeatPanel()})
            put(a.tile("Sleep timer",sleepLabel(),R.drawable.ic_timer){sleepTimer()})
            put(a.tile("Playback statistics",res=R.drawable.ic_info){info()})
            if(compat==null&&!now.audio&&!listenOnly)put(a.tile("Frame step",res=R.drawable.ic_film){framePanel()})
            if(!privateQueue)put(a.onOff("Background playback",backgroundKey,backgroundDefault){updateBackground();more()})
            if(!privateQueue&&!now.audio&&!listenOnly)put(a.tile("Floating video","Drag over the Riffwren library · Tap to pause or play",R.drawable.ic_minimize2){floatingVideo()})
            if(canListenOnly)put(a.tile("Audio only",if(listenOnly)"On" else "Off",R.drawable.ic_headphones,listenOnly){toggleListenOnly()})
            if(now.audio)put(a.tile("Equalizer","10 bands and preamp",R.drawable.ic_slidersvertical){a.musicEqualizer()})
            if(compat==null)put(a.tile("Sound effects",if(now.audio)"Bass, balance & volume levelling" else "Equalizer, bass, balance & volume levelling",R.drawable.ic_slidersvertical){sound.show(p.audioSessionId,engine.gain)})
            if(!now.audio)put(a.tile("Video tools",res=R.drawable.ic_monitorplay){a.videoTools.show(this@Watch,screen)})
            if(!privateQueue)put(a.tile(if(now.audio)"File tools" else "Export",if(now.audio)"Copy, move, rename or delete" else "Screenshot, trim or extract audio",R.drawable.ic_clapperboard){a.exports.show(now,position)})
            if(!now.audio)put(a.tile("All aspect ratios","Tap the ratio button to cycle",R.drawable.ic_ratio){
                a.options("Aspect ratio",ratios.values.toList(),ratios.keys.indexOf(ratio)){
                    chooseRatio(ratios.keys.elementAt(it))
                }
            })
            if(!now.audio)put(a.tile("Edit controls","Drag buttons in this orientation",R.drawable.ic_pencil){deck.begin()})
            put(a.tile("Player themes",res=R.drawable.ic_palette){a.skins()})
            if(!now.audio)put(a.tile("Gestures & defaults",res=R.drawable.ic_slidershorizontal){a.playbackPrefs()})
            put(a.tile("Themes & background",res=R.drawable.ic_image){a.themes()})
            if(!privateQueue)put(a.tile(if(a.flag("fav:"+now.uri))"Unstar" else "Star",res=R.drawable.ic_star){a.toggleFav(now);deck.rebuild()})
            put(a.tile("Close player",res=R.drawable.ic_x){a.exitPlayer()})
            Key.entries.filter{it !in setOf(Key.MORE,Key.MIN,Key.REPEAT,Key.LISTEN,Key.EFFECTS,Key.SLEEP,Key.BACKGROUND,Key.SHUFFLE,Key.MIRROR)&&(!now.audio||it in setOf(Key.AUDIO,Key.LEVEL,Key.MARK,Key.DECODER,Key.MUTE,Key.INFO))}.forEach{k->put(a.tile(k.caption,res=k.icon){command(k)})}
        }
    }
    private inner class QueueRow:LinearLayout(a){
        private val thumb=ImageView(a).apply{scaleType=ImageView.ScaleType.CENTER_CROP}
        private val grip=a.glyph(R.drawable.ic_gripvertical,"Reorder",a.palette.muted){}.apply{
            tag=QueueList.GRIP;pad(7)
        }
        private val lengthTag=a.label("",11,Color.WHITE,true).apply{
            background=a.round(0xC0000000.toInt(),5);pad(4,1);oneLine()
        }
        private val title=a.label("",15,Color.WHITE,true).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END}
        private val detail=a.label("",13,a.palette.muted).apply{oneLine();setPadding(0,dp(3),0,0)}
        private val edit=a.glyph(R.drawable.ic_ellipsisvertical,"Queue actions",a.onPlayerPanel){}
        init{
            gravity=Gravity.CENTER_VERTICAL;pad(0,9)
            if(now.audio)pad(20,14) else put(grip,dp(36),dp(54))
            val frame=FrameLayout(a).apply{
                background=a.round(0xFF27292E.toInt(),if(now.audio)12 else 9);clipToOutline=true
                addView(ImageView(a).apply{setImageResource(if(now.audio)R.drawable.ic_music2 else R.drawable.ic_film);setColorFilter(Color.LTGRAY)},params(dp(22),dp(22)))
                addView(thumb,params())
                if(!now.audio)addView(lengthTag,params(WRAP,WRAP,Gravity.BOTTOM or Gravity.END).apply{
                    bottomMargin=dp(3);marginEnd=dp(3)
                })
            }
            if(now.audio)put(frame,dp(49),dp(49))else put(frame,dp(94),dp(54))
            put(a.column().apply{pad(10,0);put(title);put(detail)},0,WRAP,1f)
            put(edit,dp(if(now.audio)43 else 46),dp(46))
        }
        fun bind(i:Int){
            val e=queue[i];val current=i==index
            title.text=e.title;title.setTextColor(if(current)a.playerAccent else a.onPlayerPanel)
            a.thumbnail(thumb,e)
            click{a.dialog?.dismiss();if(i!=index)start(i)}
            if(e.audio){
                title.oneLine()
                title.setTextColor(if(current)Color.WHITE else a.musicInk)
                detail.text=if(current)musicArtist else e.artist?.ifBlank{null}?:e.folder
                detail.setTextColor(if(current)Color.LTGRAY else a.musicMuted)
                setBackgroundColor(if(current)0xFF17191B.toInt() else Color.TRANSPARENT)
                edit.background=android.graphics.drawable.InsetDrawable(a.round(Color.WHITE,25),dp(3))
                edit.setImageResource(if(current&&isPlaying)R.drawable.ic_pause else R.drawable.ic_play)
                edit.setColorFilter(if(a.light)a.musicAccent else Color.BLACK)
                edit.pad(14);edit.contentDescription=if(current&&isPlaying)"Pause" else "Play"
                edit.click{a.dialog?.dismiss();if(current)toggle() else start(i)}
            }else{
                val length=if(current)duration.takeIf{it>0}?:a.knownDuration(e) else a.knownDuration(e)
                setVisible(lengthTag,length>0)
                lengthTag.text=if(length>0)LibraryRules.clock(length)else ""
                val quality=if(e.pixels>0)"${e.pixels}p" else ""
                detail.text=listOf(quality,e.ext,e.size).filter{it.isNotBlank()}.joinToString(" · ")
                detail.setTextColor(if(current)a.playerAccent else a.palette.muted)
                detail.visibility=if(detail.text.isEmpty())GONE else VISIBLE
                background=if(current)a.round((a.playerAccent and 0xffffff) or 0x26000000,15) else null
                isSelected=current
                grip.setColorFilter(if(current)a.playerAccent else a.palette.muted)
                grip.click{manageQueue(i)}
                val action=if(current)"Queue actions" else "Remove from queue"
                edit.contentDescription=a.localize(action)+" · "+e.title
                edit.setImageResource(if(current)R.drawable.ic_ellipsisvertical else R.drawable.ic_x)
                edit.setColorFilter(if(current)a.playerAccent else a.palette.muted)
                edit.pad(12)
                edit.click{
                    if(queue.getOrNull(i)===e){
                        if(i==index)manageQueue(i)else removeFromQueue(i)
                    }
                }
            }
            setOnLongClickListener{manageQueue(i);true}
        }
    }
    private var refreshQueue:(()->Unit)?=null
    private fun queuePanel(){
        a.dialog?.dismiss()
        refreshQueue=null
        val dlg=Dialog(a,android.R.style.Theme_Material_Dialog_NoActionBar)
        a.dialog=dlg
        val music=now.audio
        val outer=a.column().apply{
            background=if(music)a.round(a.palette.bg,32).apply{
                if(a.glass)alpha=233
                cornerRadii=floatArrayOf(dp(34).toFloat(),dp(34).toFloat(),dp(34).toFloat(),dp(34).toFloat(),0f,0f,0f,0f)
            }else a.surface(23,a.palette.panel)
            pad(if(music)0 else 6)
        }
        val header=a.row()
        val count=a.label(queueCount,14,a.playerAccent,true).apply{oneLine();pad(6,0)}
        if(music){
            header.pad(10,7)
            header.put(a.glyph(R.drawable.ic_arrowleft,"Close queue",a.musicInk){dlg.dismiss()},dp(48),dp(48))
            header.put(a.label("MY PLAYLIST",11,a.musicInk,true).apply{
                gravity=Gravity.CENTER;letterSpacing=.15f
            },0,WRAP,1f)
            header.put(a.glyph(R.drawable.library_more,"Queue and repeat",a.musicInk){dlg.dismiss();repeatPanel()},dp(48),dp(48))
        }else{
            header.put(a.label("Now playing",20,a.onPlayerPanel,true).apply{pad(12,6)},0,WRAP,1f)
            header.put(count,WRAP,WRAP)
            header.put(a.glyph(R.drawable.ic_x,"Close queue",a.onPlayerPanel){dlg.dismiss()},dp(48),dp(48))
        }
        outer.put(header)
        val list=QueueList(a){from,to->moveQueue(from,to)}.apply{
            hideScrollBars()
            divider=null
            adapter=object:BaseAdapter(){
                override fun getCount()=queue.size
                override fun getItem(i:Int)=queue[i]
                override fun getItemId(i:Int)=i.toLong()
                override fun getView(i:Int,old:View?,parent:ViewGroup)=(old as? QueueRow?:QueueRow()).apply{bind(i)}
            }
        }
        if(!music)refreshQueue={
            count.text=queueCount
            (list.adapter as BaseAdapter).notifyDataSetChanged()
        }
        outer.put(list,MATCH,0,1f)
        if(music){
            val mini=a.row().apply{
                background=a.round(if(a.light)Color.WHITE else a.palette.panel,32)
                pad(22,16)
                put(a.column().apply{
                    put(a.label(musicTitle,19,a.musicInk,true).apply{oneLine()})
                    put(a.label(musicArtist,13,a.musicMuted).apply{oneLine();pad(0,3)})
                    click{dlg.dismiss()}
                },0,WRAP,1f)
                put(a.glyph(if(isPlaying)R.drawable.ic_pause else R.drawable.ic_play,"Play or pause",
                    if(a.light)Color.WHITE else Color.BLACK){dlg.dismiss();toggle()}.apply{
                    background=a.round(a.musicAccent,48);pad(19)
                },dp(58),dp(58))
            }
            outer.put(mini)
        }
        dlg.setContentView(outer);dlg.setCanceledOnTouchOutside(true)
        val refresh=refreshQueue
        dlg.setOnDismissListener{
            if(refreshQueue===refresh)refreshQueue=null
            if(a.dialog===dlg)a.dialog=null
        }
        val w=dlg.window!!
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));w.setDimAmount(if(music).27f else .16f)
        if(music)a.blurBehind(w)
        val bounds=a.windowManager.currentWindowMetrics.bounds
        val wide=bounds.width()>bounds.height()
        w.setGravity(if(wide)Gravity.END or Gravity.CENTER_VERTICAL else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dlg.show()
        val width=if(wide)(bounds.width()*(if(music).50f else .45f)).toInt().coerceAtLeast(dp(345)) else bounds.width()-dp(10)
        w.setLayout(minOf(dp(490),width,bounds.width()),if(wide)bounds.height()-dp(16) else (bounds.height()*.71f).toInt())
        list.setSelectionFromTop(index,if(music)dp(65)else dp(74))
        if(!a.moves)return
        outer.translationX=if(wide)dp(48).toFloat()else 0f
        outer.translationY=if(wide)0f else dp(42).toFloat()
        outer.alpha=.35f
        outer.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(240)
            .setInterpolator(android.view.animation.OvershootInterpolator(.6f)).start()
    }
    private fun manageQueue(i:Int){
        refreshQueue=null
        a.sheet(queue[i].title){
            put(a.tile("Play from beginning"){if(i==index)seek(0) else {a.saveTime(queue[i],0,0);start(i)}})
            if(i>0)put(a.tile("Move up"){moveQueue(i,i-1)})
            if(i<queue.lastIndex)put(a.tile("Move down"){moveQueue(i,i+1)})
            if(i!=index)put(a.tile("Remove from queue","The original file stays in its folder"){
                removeFromQueue(i)
                queuePanel()
            })
        }
    }
    private fun removeFromQueue(i:Int){
        if(i==index||i !in queue.indices)return
        queue.removeAt(i)
        if(i<index)index--
        refreshQueue?.invoke()
    }
    private fun moveQueue(i:Int,to:Int){
        if(i !in queue.indices||to !in queue.indices)return
        queue.add(to,queue.removeAt(i));index=PlaybackRules.positionAfterMove(index,i,to)
        refreshQueue?.invoke()?:queuePanel()
    }
    private fun decoder(){
        a.sheet("Video decoder"){
            val notes=listOf("Android first · compatibility fallback","Hardware video only","Prefer hardware · allow fallback","LibVLC software decoding · higher power use")
            modeNames.forEachIndexed{i,name->
                put(a.tile(name,notes[i],R.drawable.ic_cpu,a.prefs.getInt("decoder",0)==i){
                    val at=position;val play=wantsPlay||p.playerError!=null||compat!=null
                    val tracks=p.trackSelectionParameters;releaseEngine()
                    cachedDecoder=false
                    a.set("decoder",i);fallback=if(i==3)true else null;engine=PlaybackEngine(a,i,!now.audio);connect()
                    p.trackSelectionParameters=tracks;load(at,play);deck.rebuild()
                })
            }
            put(a.label("HW+ is Riffwren’s hardware preference. Available formats depend on this device.",14,a.palette.muted).apply{pad(13)})
        }
    }
    private fun tracks(sub:Boolean){
        compat?.let{native->
            a.sheet(if(sub)"Subtitles" else "Audio tracks"){
                val options=native.tracks(sub)
                val local=sub&&activeSidecar!=null
                fun choose(id:Int){
                    if(native.select(sub,id)||(local||sub&&embeddedId>=0)&&id<0){
                        if(sub){
                            stopEmbedded()
                            subtitlesOff=id<0
                            native.noSub=subtitlesOff
                            selectSidecar(null)
                            // The tile dismisses its sheet before this callback, detaching the view's handler.
                            if(id>=0)this@Watch.handler.postDelayed({if(compat===native)checkEmbedded()},150)
                        }
                        save(if(sub)"vlcTrack3" else "vlcTrack1",id)
                        save(if(sub)"track3" else "track1",if(id<0)-2 else -1)
                    }else hud("Track unavailable")
                }
                val active=if(sub&&embeddedId>=0)embeddedId else native.selected(sub)
                put(a.tile("Off",selected=!local&&active==-1){choose(-1)})
                if(sub)sidecar?.let{timeline->
                    put(a.tile("External captions",selected=local){
                        subtitlesOff=false
                        native.noSub=true
                        native.select(true,-1)
                        selectSidecar(timeline)
                        save("track3",-1)
                    })
                }
                if(options.isEmpty()&&(!sub||sidecar==null))put(a.label("No tracks available",14,a.palette.muted).apply{pad(12)})
                for((id,name) in options)put(a.tile(name,selected=!local&&active==id){choose(id)})
                put(a.tile(if(sub)"Load subtitle file" else "Add external soundtrack",res=R.drawable.ic_folderopen){a.pick(if(sub)21 else 22)})
                put(a.tile("Synchronization",res=R.drawable.ic_timer){sync(sub)})
                if(if(sub)subtitle!=null else external!=null)put(a.tile("Remove external file"){
                    if(sub)unlinkSubtitle() else external=null
                    load()
                })
                if(sub)put(a.tile("Subtitle appearance","Drag subtitles up or down",R.drawable.ic_captions){captionStyle()})
            }
            return
        }
        val type=if(sub)C.TRACK_TYPE_TEXT else C.TRACK_TYPE_AUDIO
        a.sheet(if(sub)"Subtitles" else "Audio tracks"){
            val local=sub&&activeSidecar!=null
            put(a.tile("Off",selected=!local&&p.trackSelectionParameters.disabledTrackTypes.contains(type)){
                save("track$type",-2)
                if(sub){subtitlesOff=true;selectSidecar(null);clearCues()}
                p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type,true).build()
            })
            if(sub)sidecar?.let{timeline->
                put(a.tile("External captions",selected=local){
                    subtitlesOff=false
                    save("track3",-1)
                    selectSidecar(timeline)
                })
            }
            for(group in p.currentTracks.groups.filter{it.type==type})for(i in 0 until group.length){
                val f=group.getTrackFormat(i)
                val name=listOfNotNull(f.label,f.language,f.sampleMimeType?.substringAfter('/')).joinToString(" · ").ifBlank{"Track ${i+1}"}
                val compatible=!sub&&!group.isTrackSupported(i)&&a.prefs.getInt("decoder",0)!=1
                put(a.tile(name,when{group.isTrackSupported(i)->"";compatible->"Open compatibility audio tracks";else->"Unsupported"},selected=!local&&group.isTrackSelected(i)){
                    if(group.isTrackSupported(i))select(group,i)
                    else if(compatible){
                        save("track1",-1)
                        openCompatibility(position,wantsPlay,false)
                        hud("Select the audio track when playback starts")
                    }else hud("Track unavailable")
                })
            }
            if(!sub&&!now.audio)put(a.tile("From audio folders","Choose a soundtrack from your library",R.drawable.ic_music2){a.chooseSoundtrack()})
            put(a.tile(if(sub)"Load subtitle file" else "Add external soundtrack",res=R.drawable.ic_folderopen){a.pick(if(sub)21 else 22)})
            if(if(sub)subtitle!=null else external!=null)put(a.tile("Remove external file"){
                val localFile=sub&&sidecar!=null
                if(sub)unlinkSubtitle() else external=null
                save("track$type",-1)
                p.trackSelectionParameters=p.trackSelectionParameters.buildUpon().clearOverridesOfType(type).build()
                if(localFile){
                    if(!subtitlesOff)showCues(p.currentCues.cues)
                }else load()
            })
            put(a.tile("Synchronization","${if(sub)subDelay else audioDelay} ms",R.drawable.ic_timer){sync(sub)})
            if(sub){
                put(a.tile("Subtitle appearance","Drag subtitles up or down to change their height",R.drawable.ic_captions){captionStyle()})
                put(a.onOff("Match subtitles by filename","autoSubs",true){
                    if(a.flag("autoSubs")&&subtitle==null)readSubtitle(null)
                    tracks(true)
                })
                put(a.tile("Text encoding",prepared?.encoding?:Captions.charsets[a.prefs.getInt("subEncoding",0)]){
                    a.options("Text encoding",Captions.charsets,a.prefs.getInt("subEncoding",0)){
                        a.set("subEncoding",it);prepared?.let{item->readSubtitle(item.source)}
                    }
                })
                put(a.label("SRT, VTT, ASS, SSA, TTML and text-based MicroDVD SUB. For automatic matching, grant folder access to both files.",14,a.palette.muted).apply{pad(12)})
            }else put(a.tile("Sound effects",res=R.drawable.ic_slidersvertical){sound.show(p.audioSessionId,engine.gain)})
        }
    }
    private fun sync(sub:Boolean){
        var delta=if(sub)subDelay else audioDelay
        a.sheet(if(sub)"Subtitle timing" else "Audio timing"){
            val desc=a.label("$delta ms",22,a.accent,true).apply{gravity=Gravity.CENTER;pad(12)}
            put(desc)
            val pad=a.row()
            for(v in listOf(-500,-50,50,500))pad.put(a.pill(if(v>0)"+$v" else "$v"){
                delta=(delta+v).coerceIn(-30000,30000);desc.text="$delta ms"
            },0,WRAP,1f)
            put(pad)
            put(a.label("Negative plays earlier. Positive plays later.",14,a.palette.muted).apply{pad(14)})
            var speed=subSpeed
            if(sub&&(compat==null||activeSidecar!=null||embeddedId>=0)){
                val speedLabel=a.label("Subtitle speed · ${speed/1000f}×").apply{pad(12)}
                put(speedLabel)
                put(a.slider(speed-500,1000){value->speed=value+500;speedLabel.text="Subtitle speed · ${speed/1000f}×"}.apply{contentDescription="Subtitle speed"})
            }
            fun applyValues(){
                if(sub){subDelay=delta;subSpeed=speed;save("subDelay",delta.toInt());save("subSpeed",speed)}
                else{audioDelay=delta;save("audioDelay",delta.toInt())}
                if(sub&&embeddedId>=0)updateEmbedded.run()
                else if(sub&&activeSidecar!=null)updateSidecar.run()
                else compat?.let{it.audioDelay=audioDelay;it.subDelay=subDelay;it.delays()}?:load()
            }
            put(a.tile("Apply"){applyValues()})
            put(a.tile("Reset"){delta=0;speed=1000;applyValues()})
        }
    }
    private fun captionStyle(){
        a.sheet("Subtitle appearance"){
            put(a.tile("Move subtitles","Tap or drag anywhere to set the height. Pinch a visible line to resize it.",R.drawable.ic_captions){
                deck.hide()
                subtitles.positionOnNextTouch()
                hud("Tap or drag to set subtitle height")
            })
            put(a.tile("Reset subtitle position","Restore centered subtitles near the bottom",R.drawable.ic_captions){a.resetCaptionPosition();styleCaption()})
            for((key,name,min,max) in listOf(Setting("fontSize","Text size",10,36),Setting("captionBottom","Position from bottom",1,75))){
                val old=a.prefs.getInt(key,if(key=="fontSize")18 else 12)
                val text=a.label("$name · $old").apply{pad(12,6)}
                put(text);put(a.slider(old-min,max-min){v->text.text="$name · ${min+v}";if(key=="captionBottom")a.resetCaptionPosition(v+min) else a.set(key,v+min);styleCaption()})
            }
            val rendered=(compat!=null&&activeSidecar==null&&embeddedId<0)||displayedCues.any{it.bitmap!=null}
            if(rendered)put(a.label("Image subtitles can be moved, resized and tinted. Choose a text track or load a subtitle file to change the font.",14,a.palette.muted).apply{pad(12)})
            fun useOwnStyle(){
                a.set("captionSystem",false)
                a.set("embeddedStyles",false)
                styleCaption()
            }
            val enabled=a.getSystemService(CaptioningManager::class.java)?.isEnabled==true
            put(a.onOff("Use system caption style","captionSystem",enabled){styleCaption();captionStyle()})
            put(a.onOff("Use embedded text styles","embeddedStyles"){styleCaption();captionStyle()})
            put(a.tile("Typeface"){a.options("Typeface",captionFamilies,a.prefs.getInt("captionFamily",0)){
                a.set("captionFamily",it);useOwnStyle()
            }})
            put(a.onOff("Outline","captionOutline"){a.set("captionSystem",false);styleCaption();captionStyle()})
            put(a.onOff("Bold","captionBold",true){useOwnStyle();captionStyle()})
            put(a.onOff("Background","captionBox",true){useOwnStyle();captionStyle()})
            put(a.tile("Text colour"){a.options("Text colour",captionColours,a.prefs.getInt("captionColor",0)){a.set("captionColor",it);useOwnStyle()}})
        }
    }
    data class Setting(val key:String,val name:String,val min:Int,val max:Int)
    private fun marks(){
        val key="marks:"+now.uri
        val saved=a.prefs.getStringSet(key,emptySet()).orEmpty()
        a.sheet("Bookmarks"){
            put(a.tile("Bookmark here",LibraryRules.clock(position),R.drawable.ic_bookmark){
                a.prefs.edit().putStringSet(key,saved+position.toString()).apply();hud("Bookmark saved")
            })
            saved.mapNotNull{it.toLongOrNull()}.sorted().forEach{at->
                put(a.tile(LibraryRules.clock(at),res=R.drawable.ic_play){seek(at)}.apply{
                    setOnLongClickListener{a.prefs.edit().putStringSet(key,saved-at.toString()).apply();marks();true}
                })
            }
        }
    }
    private fun info(){
        compat?.let{native->
            a.sheet("Media information"){
                put(a.label(listOf(now.name,native.label,LibraryRules.clock(duration),native.tracks(false).joinToString{it.second}).joinToString("\n\n")).apply{pad(15)})
                if(!privateQueue)put(a.tile("File details"){a.exports.details(now)})
            }
            return
        }
        val video=p.videoFormat;val audio=p.audioFormat
        val hdr=when(video?.colorInfo?.colorTransfer){C.COLOR_TRANSFER_ST2084->"PQ";C.COLOR_TRANSFER_HLG->"HLG";else->"SDR or unspecified"}
        a.sheet("Media information"){
            val counters=p.videoDecoderCounters?.also{it.ensureUpdated()}
            val details=listOfNotNull(now.name,now.folder,now.size,LibraryRules.clock(duration),
                video?.let{"${it.width} × ${it.height} · ${it.sampleMimeType} · $hdr"},
                video?.frameRate?.takeIf{it>0}?.let{"$it fps"},
                video?.bitrate?.takeIf{it>0}?.let{"Video · ${it/1000} kbps"},
                engine.firstFrameMs.takeIf{it>=0}?.let{"First frame · $it ms"},
                "Audio underruns · ${engine.underruns}",
                video?.let{if(bound===direct)"Direct video surface" else "Texture output"},
                video?.let{engine.performance.capability(engine.videoDecoder,it,selectedHoldRate,host.display?.refreshRate?:0f)},
                video?.let{engine.performance.summary()},
                video?.let{"Player speed · ${speedText(p.playbackParameters.speed)} · Pitch ${p.playbackParameters.pitch}"},
                "Decoder preference · $decoderName",engine.videoDecoder.takeIf{video!=null},
                counters?.let{"${it.droppedBufferCount} dropped · ${it.renderedOutputBufferCount} rendered\n${it.maxConsecutiveDroppedBufferCount} consecutive drops (max) · ${it.droppedToKeyframeCount} keyframe skips"},
                audio?.let{"${it.sampleMimeType} · ${it.channelCount} channels"},engine.audioDecoder.takeIf{audio!=null},
                audio?.bitrate?.takeIf{it>0}?.let{"Audio · ${it/1000} kbps"},
                if(duration>0&&now.bytes>0)"Overall · ${now.bytes*8/duration} kbps" else null
            ).filter{it.isNotBlank()}.joinToString("\n\n")
            put(a.label(details).apply{pad(15)})
        }
    }
}
