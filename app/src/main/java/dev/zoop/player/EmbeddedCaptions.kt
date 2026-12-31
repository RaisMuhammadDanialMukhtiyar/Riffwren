@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import androidx.media3.common.*
import androidx.media3.common.text.Cue
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.*
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.*
import java.io.Closeable
import java.nio.ByteBuffer

/**
 * Read only the chosen text stream when VLC is doing the sound and picture.
 * All I/O and parsing run on the subtitle worker. Keep a short window around the
 * playback clock and skip compressed audio/video bytes without decoding them.
 */
internal class EmbeddedCaptions(
    private val app:Context,private val entry:Entry,private val ordinal:Int,private val trackCount:Int
):Closeable,ExtractorOutput{
    data class Window(val start:Long,val end:Long,val packets:List<CuesWithTiming>,val replace:Boolean){
        fun at(time:Long):List<Cue>{
            if(time !in start..end)return emptyList()
            val begun=packets.filter{it.startTimeUs<=time}
            return (if(replace)begun.takeLast(1) else begun).filter{
                it.endTimeUs==C.TIME_UNSET||it.endTimeUs>time
            }.flatMap{it.cues}.filter{!it.text.isNullOrBlank()||it.bitmap!=null}
        }
    }
    private val signal=CancellationSignal()
    private var extractor:Extractor?=null
    private lateinit var input:DefaultExtractorInput
    private var file:java.io.FileInputStream?=null
    private val seek=PositionHolder()
    private var map:SeekMap?=null
    private var parsedTracks=false
    private var ordinalNext=0
    private var textIndex=-1
    private var parser:SubtitleParser?=null
    private var format:Format?=null
    private var through=-1L
    private var floor=0L
    private var eof=false
    private val packets=mutableListOf<CuesWithTiming>()
    private var discard=false
    private var cursor=0L
    private var length=0L
    private var base=0L
    private val cache=ByteBuffer.allocate(16384).apply{limit(0)}
    private var page=0L
    private val reader=DataReader{data,off,len->
        signal.throwIfCanceled()
        if(cursor>=length)return@DataReader C.RESULT_END_OF_INPUT
        val available=minOf(len.toLong(),length-cursor).toInt()
        if(discard){cursor+=available;return@DataReader available}
        if(cursor<page||cursor>=page+cache.limit()){
            page=cursor
            cache.clear()
            cache.limit(minOf(cache.capacity().toLong(),length-page).toInt())
            if(checkNotNull(file).channel.read(cache,base+page)<=0)return@DataReader C.RESULT_END_OF_INPUT
            cache.flip()
        }
        cache.position((cursor-page).toInt())
        val n=minOf(available,cache.remaining())
        cache.get(data,off,n)
        cursor+=n
        n
    }
    private fun jump(to:Long){
        require(to in 0..length)
        cursor=to;input=DefaultExtractorInput(reader,to,length)
    }
    private fun start(){
        val uri=Uri.parse(entry.uri)
        require(uri.scheme=="content"||uri.scheme=="file")
        val asset=checkNotNull(app.contentResolver.openAssetFileDescriptor(uri,"r",signal))
        base=asset.startOffset
        val stream=try{asset.createInputStream()}catch(e:Exception){asset.close();throw e}
        file=stream
        val size=stream.channel.size()-base
        length=asset.declaredLength.takeIf{it>=0}?.coerceAtMost(size)?:size
        require(length>0)
        jump(0)
        val ext=when(entry.ext){
            "MKV","WEBM","MKA"->MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED,MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA)
            "MP4","M4V","MOV","M4A"->Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED,Mp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA)
            else->error("Unsupported container")
        }
        extractor=ext
        require(ext.sniff(input));input.resetPeekPosition()
        ext.init(this)
        repeat(512){
            step()
            if(parsedTracks&&map!=null)return
            require(!eof)
        }
        error("No subtitle index")
    }
    private fun step(){
        signal.throwIfCanceled()
        when(checkNotNull(extractor).read(input,seek)){
            Extractor.RESULT_SEEK->jump(seek.position)
            Extractor.RESULT_END_OF_INPUT->eof=true
        }
    }
    fun read(timeUs:Long):Window{
        if(extractor==null)start()
        val time=timeUs.coerceAtLeast(0)
        if(time<floor||(!eof&&time>through+12_000_000)){
            val index=checkNotNull(map)
            require(index.isSeekable)
            val point=index.getSeekPoints((time-8_000_000).coerceAtLeast(0)).first
            jump(point.position)
            checkNotNull(extractor).seek(point.position,point.timeUs)
            packets.clear();parser?.reset();used=0;eof=false;through=point.timeUs
        }
        floor=(time-6_000_000).coerceAtLeast(0)
        var budget=30000
        while(!eof&&through<time+5_000_000){
            require(--budget>0)
            step()
        }
        val replace=checkNotNull(parser).cueReplacementBehavior==Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE
        packets.sortBy{it.startTimeUs}
        if(replace){
            val old=packets.indexOfLast{it.startTimeUs<=floor}
            if(old>0)packets.subList(0,old).clear()
        }else packets.removeAll{it.endTimeUs!=C.TIME_UNSET&&it.endTimeUs<floor}
        return Window(floor,if(eof)Long.MAX_VALUE else through,packets.toList(),replace)
    }
    override fun seekMap(seekMap:SeekMap){map=seekMap}
    override fun endTracks(){
        require(ordinalNext==trackCount&&parser!=null)
        parsedTracks=true
    }
    private val skip=object:TrackOutput by DiscardingTrackOutput(){
        override fun sampleData(input:DataReader,length:Int,allowEndOfInput:Boolean,sampleDataPart:Int):Int{
            if(input !is ExtractorInput)return DiscardingTrackOutput().sampleData(input,length,allowEndOfInput,sampleDataPart)
            discard=true
            try{return if(input.skipFully(length,allowEndOfInput))length else C.RESULT_END_OF_INPUT}
            finally{discard=false}
        }
        override fun sampleMetadata(timeUs:Long,flags:Int,size:Int,offset:Int,cryptoData:TrackOutput.CryptoData?){
            through=maxOf(through,timeUs)
        }
    }
    override fun track(id:Int,type:Int):TrackOutput=when(type){
        C.TRACK_TYPE_TEXT->if(ordinalNext++==ordinal){textIndex=id;text}else DiscardingTrackOutput()
        C.TRACK_TYPE_AUDIO,C.TRACK_TYPE_VIDEO->skip
        else->DiscardingTrackOutput()
    }
    private var used=0
    private val bytes=ByteArray(256*1024)
    private val text=object:TrackOutput{
        override fun format(format:Format){
            require(format.sampleMimeType in listOf(MimeTypes.APPLICATION_SUBRIP,MimeTypes.TEXT_SSA,
                MimeTypes.TEXT_VTT,MimeTypes.APPLICATION_TX3G,MimeTypes.APPLICATION_MP4VTT,MimeTypes.APPLICATION_TTML))
            this@EmbeddedCaptions.format=format
            parser=DefaultSubtitleParserFactory().create(format)
        }
        override fun sampleData(data:ParsableByteArray,length:Int,sampleDataPart:Int){
            require(length<=bytes.size-used)
            data.readBytes(bytes,used,length);used+=length
        }
        override fun sampleData(input:DataReader,length:Int,allowEndOfInput:Boolean,sampleDataPart:Int):Int{
            require(length<=bytes.size-used)
            val n=input.read(bytes,used,length)
            if(n>0)used+=n else if(!allowEndOfInput)throw java.io.EOFException()
            return n
        }
        override fun sampleMetadata(timeUs:Long,flags:Int,size:Int,offset:Int,cryptoData:TrackOutput.CryptoData?){
            require(cryptoData==null&&offset==0&&size==used)
            val baseTime=checkNotNull(this@EmbeddedCaptions.format).subsampleOffsetUs
            val before=packets.size
            val decoder=checkNotNull(parser)
            decoder.parse(bytes,0,used,SubtitleParser.OutputOptions.allCues()){packet->
                val start=if(packet.startTimeUs==C.TIME_UNSET)timeUs else
                    packet.startTimeUs+if(baseTime==Format.OFFSET_SAMPLE_RELATIVE)timeUs else baseTime
                require(packets.size<2048)
                // Some MP4 muxers write the clear sample beside the *next* line, long
                // after its timestamp. Resolve its time from the sample table up front.
                val stamps=(extractor as? Mp4Extractor)?.getSampleTimestampsUs(textIndex)
                val index=stamps?.binarySearch(timeUs)?:-1
                val next=if(index>=0)stamps?.getOrNull(index+1)else null
                val duration=if(packet.durationUs==C.TIME_UNSET&&next!=null&&next>start)next-start else packet.durationUs
                packets.add(CuesWithTiming(packet.cues,start,duration))
            }
            // An empty timed-text sample clears the preceding MP4 caption.
            if(packets.size==before&&decoder.cueReplacementBehavior==Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE){
                packets.add(CuesWithTiming(emptyList(),timeUs,C.TIME_UNSET))
            }
            used=0
        }
    }
    fun cancel(){signal.cancel()}
    override fun close(){
        extractor?.release();extractor=null
        file?.close();file=null
    }
}
