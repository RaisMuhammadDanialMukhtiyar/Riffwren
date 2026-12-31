@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.media.MediaCodecList
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale

/** Bounded, per-item counters. Never sample the UI, allocate or log for each video frame. */
class PlaybackMetrics {
    private class Edge(val start:Long=System.nanoTime()){
        @Volatile var delayMs:Long?=null
    }
    private var press:Edge?=null
    private var release:Edge?=null
    @Volatile private var pending:Edge?=null
    private var ready=false
    private var stalls=0
    private var starts=0
    private var initTime=-1L
    private var heldAt=0L
    private var speed=0f
    private var before:Sample?=null
    private var result:String?=null
    private data class Sample(val counters:DecoderCounters?,val rendered:Int,val dropped:Int,
        val started:Int,val underruns:Int,val stalls:Int)
    private fun sample(engine:PlaybackEngine):Sample{
        val c=engine.player.videoDecoderCounters?.also{it.ensureUpdated()}
        return Sample(c,c?.renderedOutputBufferCount?:0,c?.droppedBufferCount?:0,starts,engine.underruns,stalls)
    }
    fun reset(){
        ready=false;stalls=0;starts=0;initTime=-1L;before=null;result=null
        press=null;release=null;pending=null;speed=0f
    }
    fun state(state:Int){
        if(state==Player.STATE_BUFFERING&&ready)stalls++
        ready=state==Player.STATE_READY
    }
    fun decoderStarted(ms:Long){starts++;initTime=ms}
    fun begin(engine:PlaybackEngine,rate:Float){
        press=null;release=null;pending=null
        before=sample(engine);heldAt=SystemClock.elapsedRealtime();result=null;speed=rate
    }
    fun adjusted(rate:Float){speed=rate}
    fun finish(engine:PlaybackEngine){
        val first=before?:return
        val last=sample(engine)
        val frames=if(last.counters!=null&&last.counters===first.counters)
            "${last.rendered-first.rendered} rendered · ${last.dropped-first.dropped} dropped"
        else "No continuous decoder sample"
        result="Last hold · ${SystemClock.elapsedRealtime()-heldAt} ms · ended at $speed×\n$frames\n"+
            "${last.started-first.started} decoder starts · ${last.underruns-first.underruns} audio underruns · ${last.stalls-first.stalls} rebuffers"
        before=null
    }
    // Queue the marker behind the speed command on Media3's playback thread.
    // The main-thread playback-parameter listener acknowledges requests optimistically.
    fun transition(player:ExoPlayer,rate:Float,entering:Boolean){
        val edge=Edge()
        if(entering)press=edge else release=edge
        player.playbackParameters=androidx.media3.common.PlaybackParameters(rate,1f)
        player.createMessage{_,_->pending=edge}.send()
    }
    fun frame(releaseNs:Long){
        val edge=pending?:return
        pending=null
        val scheduled=if(releaseNs==C.TIME_UNSET)System.nanoTime() else releaseNs
        edge.delayMs=((scheduled-edge.start)/1_000_000L).coerceAtLeast(0)
    }
    fun summary():String{
        val data=mutableListOf("Video decoder starts · $starts   Rebuffers · $stalls")
        if(initTime>=0)data.add("Decoder initialization · $initTime ms")
        result?.let{
            data.add(it)
            fun ms(edge:Edge?)=edge?.delayMs?.let{value->"$value ms"}?:"—"
            data.add("Command to next scheduled frame\nHold ${ms(press)} · Release ${ms(release)}")
        }
        return data.joinToString("\n\n")
    }

    // Query the component that actually opened, not just the requested preference.
    // Capability queries run only when the statistics page is requested.
    fun capability(name:String,f:Format,selected:Float,hz:Float):String{
        fun decimal(v:Float)=String.format(Locale.US,"%.1f",v)
        val lines=mutableListOf<String>()
        val component=runCatching{MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull{
            !it.isEncoder&&(it.name==name||it.canonicalName==name)
        }}.getOrNull()
        lines.add(when{
            component?.isHardwareAccelerated==true->"Hardware accelerated"
            component?.isSoftwareOnly==true->"Software decoder"
            else->"Acceleration unknown"
        })
        if(f.frameRate>0&&f.width>0&&f.height>0){
            val target=f.frameRate*(speed.takeIf{it>0}?:selected)
            lines.add("Hold target · ${decimal(target)} fps · Display ${decimal(hz)} Hz")
            if(hz>0&&target>hz+.5f)lines.add("Target exceeds the current display refresh rate.")
            val caps=runCatching{component?.getCapabilitiesForType(f.sampleMimeType!!)?.videoCapabilities}.getOrNull()
            val supported=runCatching{caps?.areSizeAndRateSupported(f.width,f.height,target.toDouble())}.getOrNull()
            if(supported==false)lines.add("Above the decoder’s advertised size or frame rate.")
            if(supported==true)lines.add("Within advertised decoder limits. Sustained performance may vary.")
        }
        return lines.joinToString("\n")
    }
}
