@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.media.AudioFormat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioMixingUtil
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/**
 * Only accept decoded samples, even at 1x. Otherwise a device advertising E-AC-3
 * can bypass the decoder, leaving no samples for Sonic or for a new stereo route.
 * The renderer can still select compressed tracks through a decoder.
 */
internal class MovieAudioSink(sink:AudioSink,private val stereo:MovieStereo):ForwardingAudioSink(sink){
    override fun supportsFormat(format:Format)=getFormatSupport(format)!=AudioSink.SINK_FORMAT_UNSUPPORTED
    override fun getFormatSupport(format:Format)=
        if(format.sampleMimeType==MimeTypes.AUDIO_RAW)super.getFormatSupport(format)
        else AudioSink.SINK_FORMAT_UNSUPPORTED
    override fun getFormatOffloadSupport(format:Format)=AudioOffloadSupport.DEFAULT_UNSUPPORTED

    override fun configure(audioSinkConfig:AudioSink.AudioSinkConfig){
        // AudioProcessor.AudioFormat carries the channel count but drops the speaker layout.
        stereo.channelMask=audioSinkConfig.format.channelMask
        super.configure(audioSinkConfig)
    }
}

/** Fold surround into the same stereo layout before gain, balance and time stretching. */
internal class MovieStereo:BaseAudioProcessor(){
    var channelMask=Format.NO_VALUE
    private var pending:ChannelMixingMatrix?=null
    private var active:ChannelMixingMatrix?=null

    override fun onConfigure(format:AudioProcessor.AudioFormat):AudioProcessor.AudioFormat{
        val count=format.channelCount
        pending=null
        if(count<=2||format.encoding!=C.ENCODING_PCM_16BIT)return AudioProcessor.AudioFormat.NOT_SET
        var mask=channelMask.takeIf{it>0&&it.countOneBits()==count}?:Util.getAudioTrackChannelConfig(count)
        // Android interleaves channels in ascending order of their position bits.
        val weights=FloatArray(count*2)
        var left=0f
        var right=0f
        for(i in 0 until count){
            val channel=mask.takeLowestOneBit()
            mask=mask xor channel
            val index=2*i
            when(channel){
                AudioFormat.CHANNEL_OUT_FRONT_LEFT->weights[index]=1f
                AudioFormat.CHANNEL_OUT_FRONT_RIGHT->weights[index+1]=1f
                AudioFormat.CHANNEL_OUT_BACK_LEFT,AudioFormat.CHANNEL_OUT_SIDE_LEFT,
                AudioFormat.CHANNEL_OUT_FRONT_LEFT_OF_CENTER->weights[index]=.7071f
                AudioFormat.CHANNEL_OUT_BACK_RIGHT,AudioFormat.CHANNEL_OUT_SIDE_RIGHT,
                AudioFormat.CHANNEL_OUT_FRONT_RIGHT_OF_CENTER->weights[index+1]=.7071f
                else->{
                    val level=when(channel){
                        AudioFormat.CHANNEL_OUT_FRONT_CENTER->.7071f
                        AudioFormat.CHANNEL_OUT_LOW_FREQUENCY->.25f
                        else->.5f
                    }
                    weights[index]=level
                    weights[index+1]=level
                }
            }
            left+=weights[index]
            right+=weights[index+1]
        }
        // Reserve headroom even when all channels peak together.
        pending=ChannelMixingMatrix(count,2,weights).scaleBy(1f/maxOf(1f,left,right))
        return AudioProcessor.AudioFormat(format.sampleRate,2,format.encoding)
    }

    // A new track may be configured while the previous one is still draining.
    override fun onFlush(streamMetadata:AudioProcessor.StreamMetadata){active=pending}

    override fun queueInput(inputBuffer:ByteBuffer){
        if(!inputBuffer.hasRemaining())return
        val frames=inputBuffer.remaining()/inputAudioFormat.bytesPerFrame
        val output=replaceOutputBuffer(frames*outputAudioFormat.bytesPerFrame)
        AudioMixingUtil.mix(inputBuffer,inputAudioFormat,output,outputAudioFormat,checkNotNull(active),frames,false,true)
        output.flip()
    }
}
