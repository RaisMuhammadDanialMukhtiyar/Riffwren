@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class,androidx.media3.common.util.ExperimentalApi::class)
package dev.zoop.player

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import androidx.media3.common.*
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.audio.*
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.*
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.CueEncoder

/** Only amplify PCM16. Independent of Android media volume, never persist boosted levels. */
class Gain:BaseAudioProcessor(){
    @Volatile var multiplier=1f
    @Volatile var normalize=false
    @Volatile var balance=0
    @Volatile var mono=false
    private var gain=1f
    internal val music=MusicFilter()
    override fun onFlush(streamMetadata:AudioProcessor.StreamMetadata){
        gain=1f;music.reset()
    }
    override fun onConfigure(format:AudioProcessor.AudioFormat):AudioProcessor.AudioFormat =
        if(format.encoding==C.ENCODING_PCM_16BIT)format else AudioProcessor.AudioFormat.NOT_SET
    override fun queueInput(inputBuffer:ByteBuffer){
        // Media3 polls with EMPTY_BUFFER before decoding. It's also our initial output buffer.
        if(!inputBuffer.hasRemaining())return
        val factor=multiplier.coerceIn(1f,2f)
        val dst=replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
        val stereo=inputAudioFormat.channelCount==2
        val mix=mono&&stereo
        val pan=if(stereo)balance/100f else 0f
        val adaptive=normalize
        if(factor==1f&&!adaptive&&!mix&&pan==0f)dst.put(inputBuffer) else{
            inputBuffer.order(ByteOrder.nativeOrder())
            val startGain=if(adaptive)gain else 1f
            // Smooth short-term RMS levelling. Gate silence, limit peaks and release slowly.
            if(adaptive&&inputBuffer.remaining()>=2){
                val samples=inputBuffer.asShortBuffer()
                val count=samples.remaining()
                var peak=0
                var energy=0.0
                while(samples.hasRemaining()){
                    val sample=abs(samples.get().toInt())
                    peak=max(peak,sample)
                    energy+=sample*sample
                }
                val rms=sqrt(energy/count).toFloat()
                val seconds=count.toFloat()/inputAudioFormat.channelCount/inputAudioFormat.sampleRate
                val desired=if(rms<100)1f else min(4100f/rms,31000f/peak).coerceIn(.2f,2f)
                gain+=(desired-gain)*(1f-exp(-seconds/if(desired<gain).03f else .65f))
            }else gain=1f
            val step=(gain-startGain)/inputBuffer.remaining().coerceAtLeast(1)
            val left=1f-max(0f,pan)
            val right=1f+min(0f,pan)
            while(inputBuffer.remaining()>=4&&stereo){
                val scale=factor*(gain-step*inputBuffer.remaining())
                val l=inputBuffer.short
                val r=inputBuffer.short
                val m=((l+r)/2).toShort()
                dst.putShort(PlaybackRules.boosted(if(mix)m else l,scale*left))
                dst.putShort(PlaybackRules.boosted(if(mix)m else r,scale*right))
            }
            while(inputBuffer.remaining()>=2)dst.putShort(PlaybackRules.boosted(inputBuffer.short,factor*gain))
            if(inputBuffer.hasRemaining())dst.put(inputBuffer.get())
        }
        dst.flip()
        music.process(dst,inputAudioFormat.sampleRate,inputAudioFormat.channelCount)
    }
}

class PlaybackEngine @JvmOverloads constructor(private val app:Context,mode:Int,video:Boolean=false){
    val gain=Gain()
    private val renderers=object:DefaultRenderersFactory(app){
        override fun buildAudioSink(context:Context,enableFloatOutput:Boolean,enableAudioTrackPlaybackParams:Boolean):AudioSink {
            val builder=DefaultAudioSink.Builder(context)
            if(!video)return builder.setAudioProcessors(arrayOf(gain)).build()
            val stereo=MovieStereo()
            val sink=builder.setEnableFloatOutput(false).setEnableAudioOutputPlaybackParameters(false)
                .setAudioProcessors(arrayOf(stereo,gain)).build()
            return MovieAudioSink(sink,stereo)
        }
        override fun buildAudioRenderers(context:Context,extensionRendererMode:Int,mediaCodecSelector:MediaCodecSelector,
            enableDecoderFallback:Boolean,audioSink:AudioSink,eventHandler:Handler,eventListener:AudioRendererEventListener,
            out:ArrayList<Renderer>){
            if(!video){
                super.buildAudioRenderers(context,extensionRendererMode,mediaCodecSelector,enableDecoderFallback,
                    audioSink,eventHandler,eventListener,out)
                return
            }
            out.add(object:MediaCodecAudioRenderer(context,codecAdapterFactory,mediaCodecSelector,
                enableDecoderFallback,eventHandler,eventListener,audioSink){
                // Don't send a new operating rate to the audio codec on every hold or drag.
                // The PCM processor handles the actual speed change, including on speakers.
                override fun getCodecOperatingRateV23(targetPlaybackSpeed:Float,format:Format,
                    streamFormats:Array<out Format>)=CODEC_OPERATING_RATE_UNSET

                override fun getMediaFormat(format:Format,codecMimeType:String,codecMaxInputSize:Int,
                    codecOperatingRate:Float):MediaFormat =
                    super.getMediaFormat(format,codecMimeType,codecMaxInputSize,codecOperatingRate).apply{
                        // Let the decoder use its own mix metadata. MovieStereo handles decoders
                        // that ignore this hint and tracks already supplied as multichannel PCM.
                        if(format.channelCount>2&&!containsKey(MediaFormat.KEY_CHANNEL_MASK))
                            setInteger(MediaFormat.KEY_MAX_OUTPUT_CHANNEL_COUNT,2)
                    }
            })
        }
    }.apply{
        setEnableDecoderFallback(true)
        // Keep reference frames before an exact seek inside the codec, off the display surface.
        if(video)experimentalSetEnableMediaCodecBufferDecodeOnlyFlag(true)
        setMediaCodecSelector(MediaCodecSelector{mime,secure,tunnel->
            val codecs=MediaCodecSelector.DEFAULT.getDecoderInfos(mime,secure,tunnel)
            if(!mime.startsWith("video/"))codecs else when(mode){
                1->codecs.filter{it.hardwareAccelerated}
                0,2->codecs.sortedByDescending{it.hardwareAccelerated}
                3->codecs.filter{it.softwareOnly}
                else->codecs
            }
        })
    }
    val performance=PlaybackMetrics()
    var videoDecoder=""
    var audioDecoder=""
    var firstFrameMs=-1L
    var underruns=0
    fun diagnostic(error:PlaybackException):String{
        val ex=error as? ExoPlaybackException
        val v=ex?.rendererFormat?:player.videoFormat
        val codec=generateSequence<Throwable>(error){it.cause}.take(8)
            .filterIsInstance<android.media.MediaCodec.CodecException>().firstOrNull()
        return listOf(android.os.Build.MODEL,"Media3 1.11.1",error.errorCodeName,ex?.rendererName,
            v?.sampleMimeType,v?.codecs,v?.let{"${it.width}x${it.height} @${it.frameRate}"},
            videoDecoder,audioDecoder,codec?.diagnosticInfo,"firstFrameMs=$firstFrameMs","underruns=$underruns")
            .filterNotNull().joinToString(" · ")
    }
    private val allowTunneling=video&&app.getSharedPreferences("zoop",Context.MODE_PRIVATE).getBoolean("tunneling",false)
    private val selector=androidx.media3.exoplayer.trackselection.DefaultTrackSelector(app).apply{
        if(video)setParameters(buildUponParameters().setConstrainAudioChannelCountToDeviceCapabilities(false))
    }
    // Sonic cannot change speed on tunneled output. Stay untunneled after the first
    // change so repeated holds and releases don't repeatedly restart the decoders.
    fun prepareSpeed(speed:Float,newItem:Boolean=false){
        if(!newItem&&speed==1f)return
        val tunnel=allowTunneling&&speed==1f
        if(selector.parameters.tunnelingEnabled!=tunnel)
            selector.setParameters(selector.buildUponParameters().setTunnelingEnabled(tunnel))
    }
    val player=ExoPlayer.Builder(app,renderers)
        .setTrackSelector(selector)
        // Short initial runway for local media only. Keep the normal refill and rebuffer budgets.
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMsForLocalPlayback(
            DefaultLoadControl.DEFAULT_MIN_BUFFER_FOR_LOCAL_PLAYBACK_MS,
            DefaultLoadControl.DEFAULT_MAX_BUFFER_FOR_LOCAL_PLAYBACK_MS,
            200,DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_FOR_LOCAL_PLAYBACK_MS
        ).build())
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(if(video)C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC).build(),true)
        .setHandleAudioBecomingNoisy(true).build().apply{
            setVideoFrameMetadataListener{_,releaseTimeNs,_,_->performance.frame(releaseTimeNs)}
            addAnalyticsListener(object:AnalyticsListener {
                override fun onPlaybackStateChanged(eventTime:AnalyticsListener.EventTime,state:Int){
                    performance.state(state)
                }
                override fun onAudioUnderrun(eventTime:AnalyticsListener.EventTime,bufferSize:Int,bufferSizeMs:Long,elapsedSinceLastFeedMs:Long){underruns++}
                override fun onVideoDecoderReleased(eventTime:AnalyticsListener.EventTime,decoderName:String){if(videoDecoder==decoderName)videoDecoder=""}
                override fun onAudioDecoderReleased(eventTime:AnalyticsListener.EventTime,decoderName:String){if(audioDecoder==decoderName)audioDecoder=""}
                override fun onVideoDecoderInitialized(eventTime:AnalyticsListener.EventTime,decoderName:String,initializedTimestampMs:Long,initializationDurationMs:Long){videoDecoder=decoderName;performance.decoderStarted(initializationDurationMs)}
                override fun onAudioDecoderInitialized(eventTime:AnalyticsListener.EventTime,decoderName:String,initializedTimestampMs:Long,initializationDurationMs:Long){audioDecoder=decoderName}
            })
        }
    @JvmOverloads
    fun load(e:Entry,at:Long,caption:Uri?,captionType:CaptionType,soundtrack:Uri?,audioDelay:Long,captionDelay:Long,play:Boolean,captionSpeed:Int=1000){
        prepareSpeed(player.playbackParameters.speed,newItem=true)
        firstFrameMs=-1L;underruns=0;performance.reset()
        val builder=MediaItem.Builder().setUri(Uri.parse(e.uri))
        if(caption!=null){
            val mime=captionType.mime()
            builder.setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(caption)
                .setLabel("External captions").setMimeType(mime).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()))
        }
        val factory=DefaultMediaSourceFactory(LocalMediaSource.factory(app))
        val main=factory.createMediaSource(builder.build())
        val media=if(soundtrack!=null)MergingMediaSource(true,false,main,factory.createMediaSource(MediaItem.fromUri(soundtrack)))else main
        val timed=if(audioDelay!=0L||captionDelay!=0L||captionSpeed!=1000)TimedSource(media,audioDelay*1000,captionDelay*1000,captionSpeed)else media
        player.setMediaSource(timed,at.coerceAtLeast(0))
        player.prepare()
        player.playWhenReady=play
    }
}

// Delay is expressed in media time. Re-prepare at the same position to discard buffered samples.
private class TimedSource(source:MediaSource,val audioUs:Long,val textUs:Long,val speed:Int):WrappingMediaSource(source){
    override fun createPeriod(id:MediaSource.MediaPeriodId,allocator:Allocator,startPositionUs:Long):MediaPeriod =
        TimedPeriod(super.createPeriod(id,allocator,startPositionUs),audioUs,textUs,speed)
    override fun releasePeriod(mediaPeriod:MediaPeriod){super.releasePeriod((mediaPeriod as TimedPeriod).base)}
}
private class TimedPeriod(val base:MediaPeriod,val audioUs:Long,val textUs:Long,val speed:Int):MediaPeriod by base{
    override fun prepare(callback:MediaPeriod.Callback,positionUs:Long){
        base.prepare(object:MediaPeriod.Callback{
            override fun onPrepared(mediaPeriod:MediaPeriod){callback.onPrepared(this@TimedPeriod)}
            override fun onContinueLoadingRequested(source:MediaPeriod){callback.onContinueLoadingRequested(this@TimedPeriod)}
        },positionUs)
    }
    override fun selectTracks(selections:Array<out ExoTrackSelection?>,mayRetainStreamFlags:BooleanArray,streams:Array<out SampleStream?>,streamResetFlags:BooleanArray,positionUs:Long):Long{
        @Suppress("UNCHECKED_CAST")
        val writable=streams as Array<SampleStream?>
        val old=streams.copyOf()
        val orig=Array<SampleStream?>(streams.size){(old[it] as? TimedStream)?.base?:old[it]}
        val result=base.selectTracks(selections,mayRetainStreamFlags,orig,streamResetFlags,positionUs)
        orig.forEachIndexed{i,s->
            val delta=when(selections[i]?.trackGroup?.type){C.TRACK_TYPE_AUDIO->audioUs;C.TRACK_TYPE_TEXT->textUs;else->0L}
            val rate=if(selections[i]?.trackGroup?.type==C.TRACK_TYPE_TEXT)speed else 1000
            val before=old[i] as? TimedStream
            writable[i]=when{
                s==null||(delta==0L&&rate==1000) -> s
                before!=null&&before.base===s&&before.delta==delta&&before.rate==rate -> before
                else->TimedStream(s,delta,rate)
            }
        }
        return result
    }
}
private class TimedStream(val base:SampleStream,val delta:Long,val rate:Int):SampleStream by base{
    private var encodedCues=false
    override fun readData(holder:FormatHolder,buffer:DecoderInputBuffer,flags:Int):Int{
        val code=base.readData(holder,buffer,flags)
        if(code==C.RESULT_FORMAT_READ)encodedCues=holder.format?.sampleMimeType==MimeTypes.APPLICATION_MEDIA3_CUES
        if(code==C.RESULT_BUFFER_READ&&!buffer.isEndOfStream&&buffer.timeUs!=C.TIME_UNSET){
            buffer.timeUs=buffer.timeUs*1000/rate+delta
            val data=buffer.data
            if(encodedCues&&rate!=1000&&data!=null&&data.position()>0){
                val bytes=ByteArray(data.position())
                data.flip();data.get(bytes)
                val cue=CueDecoder().decode(buffer.timeUs,bytes,0,bytes.size)
                if(cue.durationUs>=0){
                    val scaled=CueEncoder().encode(cue.cues,cue.durationUs*1000/rate)
                    data.clear();buffer.ensureSpaceForWrite(scaled.size)
                    buffer.data!!.put(scaled)
                }
            }
        }
        return code
    }
    override fun skipData(positionUs:Long)=base.skipData(((positionUs-delta)*rate/1000).coerceAtLeast(0L))
}

internal fun CaptionType.mime()=when(this){
    CaptionType.VTT->MimeTypes.TEXT_VTT
    CaptionType.SSA->MimeTypes.TEXT_SSA
    CaptionType.TTML->MimeTypes.APPLICATION_TTML
    CaptionType.SRT->MimeTypes.APPLICATION_SUBRIP
}
