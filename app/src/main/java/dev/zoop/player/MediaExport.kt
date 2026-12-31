@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.content.Context
import android.graphics.Bitmap
import android.media.*
import android.net.Uri
import android.provider.DocumentsContract
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal class ExportError(message:String):Exception(message)
internal fun fail(message:String):Nothing=throw ExportError(message)
internal fun checkRunning(){
    if(Thread.currentThread().isInterrupted)throw InterruptedException()
}

internal data class StreamInfo(val index:Int,val mime:String,val description:String)
internal data class MediaDetails(val details:Map<String,String>,val duration:Long,val tracks:List<StreamInfo>,val mp3:Boolean)
internal data class Selection(val start:Long,val end:Long,val duration:Long,val remove:Boolean)

private inline fun <T> source(ctx:Context,e:Entry,block:(MediaExtractor)->T):T{
    val x=MediaExtractor()
    try{
        x.setDataSource(ctx,Uri.parse(e.uri),null)
        return block(x)
    }finally{x.release()}
}

// Android's HEVC csd-0 usually concatenates start-code-prefixed VPS, SPS and PPS.
internal fun hevcInfo(bytes:ByteArray):String?=runCatching{
    val start=(0 until bytes.size-4).firstOrNull{i->
        bytes[i]==0.toByte()&&bytes[i+1]==0.toByte()&&bytes[i+2]==1.toByte()&&
            (bytes[i+3].toInt() and 0x7e)==66
    }?:return null
    val sps=androidx.media3.container.NalUnitUtil.parseH265SpsNalUnit(bytes,start+3,bytes.size,null)
    val level=sps.profileTierLevel?.generalLevelIdc?.let{if(it%30==0)"Level ${it/30}" else "Level ${it/30}.${it%30/3}"}
    val profile=when(val id=sps.profileTierLevel?.generalProfileIdc){
        1->"Main";2->"Main 10";3->"Main Still Picture";null->null;else->"Profile $id"
    }
    listOfNotNull(profile,level,"${8+sps.bitDepthLumaMinus8}-bit").joinToString(" · ")
}.getOrNull()

internal fun inspect(ctx:Context,e:Entry):MediaDetails{
    val uri=Uri.parse(e.uri)
    val path=when{
        uri.scheme=="file"->uri.path.orEmpty()
        uri.authority=="com.android.externalstorage.documents"->runCatching{DocumentsContract.getDocumentId(uri)}.getOrDefault(e.folder)
        e.parent.isNotEmpty()->e.parent.substringAfter('\n').trimEnd('/')+"/"+e.name
        else->e.folder
    }
    val info=linkedMapOf("File" to e.name,"Path" to path)
    var size=e.bytes
    if(size<=0)size=runCatching{ctx.contentResolver.openFileDescriptor(uri,"r")?.use{it.statSize}}.getOrNull()?:0L
    if(size>0)info["Size"]=android.text.format.Formatter.formatFileSize(ctx,size)+" · "+java.text.NumberFormat.getIntegerInstance().format(size)+" bytes"
    if(e.modified>0)info["Modified"]=java.text.DateFormat.getDateTimeInstance().format(java.util.Date(e.modified))
    info["Extension"]=e.ext
    val tracks=mutableListOf<StreamInfo>()
    var duration=e.lengthMs
    var fps=""
    runCatching{
        MediaMetadataRetriever().use{r->
            r.setDataSource(ctx,uri)
            fun read(key:Int)=r.extractMetadata(key).orEmpty()
            duration=read(MediaMetadataRetriever.METADATA_KEY_DURATION).toLongOrNull()?:duration
            info["Container"]=read(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            run{
                for((label,key) in listOf(
                    "Title" to MediaMetadataRetriever.METADATA_KEY_TITLE,
                    "Artist" to MediaMetadataRetriever.METADATA_KEY_ARTIST,
                    "Album" to MediaMetadataRetriever.METADATA_KEY_ALBUM,
                    "Album artist" to MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST,
                    "Track number" to MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER,
                    "Genre" to MediaMetadataRetriever.METADATA_KEY_GENRE,
                    "Year" to MediaMetadataRetriever.METADATA_KEY_YEAR,
                    "Recorded" to MediaMetadataRetriever.METADATA_KEY_DATE,
                    "Video frames" to MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT,
                    "Audio bits per sample" to MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE
                ))read(key).takeIf{it.isNotBlank()}?.let{info[label]=it}
            }
            info["Overall bit rate"]=read(MediaMetadataRetriever.METADATA_KEY_BITRATE).toLongOrNull()?.let{(it/1000).toString()+" kb/s"}.orEmpty()
            fps=read(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
        }
    }
    runCatching{
        source(ctx,e){x->
            repeat(x.trackCount){i->
                val f=x.getTrackFormat(i)
                fun number(key:String)=runCatching{f.getNumber(key)?.toString()}.getOrNull()
                val mime=f.getString(MediaFormat.KEY_MIME).orEmpty()
                val codec=when(mime){
                    "video/hevc"->"HEVC (H.265)";"video/avc"->"AVC (H.264)"
                    "video/x-vnd.on2.vp9"->"VP9";"video/av01"->"AV1"
                    "audio/eac3"->"Dolby Digital Plus (E-AC-3)";"audio/eac3-joc"->"E-AC-3 JOC"
                    "audio/ac3"->"Dolby Digital (AC-3)";"audio/mp4a-latm"->"AAC"
                    else->""
                }
                val parts=mutableListOf<String>()
                if(codec.isNotEmpty())parts.add(codec)
                parts.add(mime)
                f.getString(MediaFormat.KEY_LANGUAGE)?.takeIf{it!="und"}?.let{parts.add(it)}
                if(number(MediaFormat.KEY_IS_DEFAULT)=="1")parts.add("Default")
                if(number(MediaFormat.KEY_IS_FORCED_SUBTITLE)=="1")parts.add("Forced")
                number(MediaFormat.KEY_DURATION)?.toLongOrNull()?.let{duration=maxOf(duration,it/1000)}
                number(MediaFormat.KEY_BIT_RATE)?.toIntOrNull()?.let{parts.add((it/1000).toString()+" kb/s")}
                if(mime.startsWith("video/")){
                    val w=number(MediaFormat.KEY_WIDTH)
                    val h=number(MediaFormat.KEY_HEIGHT)
                    if(w!=null&&h!=null)parts.add("$w × $h")
                    val config=if(mime=="video/hevc")runCatching{
                        f.getByteBuffer("csd-0")?.duplicate()?.let{buf->
                            val bytes=ByteArray(minOf(buf.remaining(),1024*1024))
                            buf.get(bytes);hevcInfo(bytes)
                        }
                    }.getOrNull() else null
                    if(config!=null)parts.add(config)else{
                        number(MediaFormat.KEY_PROFILE)?.let{parts.add(if(mime=="video/hevc"&&it=="2")"Main 10" else "Profile ID $it")}
                        number(MediaFormat.KEY_LEVEL)?.let{parts.add("Android level ID $it")}
                    }
                    number(MediaFormat.KEY_ROTATION)?.let{parts.add("Rotation $it°")}
                    when(number(MediaFormat.KEY_COLOR_TRANSFER)?.toIntOrNull()){
                        MediaFormat.COLOR_TRANSFER_ST2084->parts.add("HDR · PQ")
                        MediaFormat.COLOR_TRANSFER_HLG->parts.add("HDR · HLG")
                        MediaFormat.COLOR_TRANSFER_SDR_VIDEO->parts.add("SDR")
                    }
                    when(number(MediaFormat.KEY_COLOR_STANDARD)?.toIntOrNull()){
                        MediaFormat.COLOR_STANDARD_BT2020->parts.add("BT.2020")
                        MediaFormat.COLOR_STANDARD_BT709->parts.add("BT.709")
                    }
                    val rate=number(MediaFormat.KEY_FRAME_RATE)?:fps
                    parts.add(if(rate.isEmpty())"Frame rate unavailable" else "$rate fps")
                }
                number(MediaFormat.KEY_SAMPLE_RATE)?.let{parts.add("$it Hz")}
                number(MediaFormat.KEY_CHANNEL_COUNT)?.let{parts.add("$it channels")}
                val description=parts.joinToString(" · ")
                val kind=when{mime.startsWith("video/")->"Video";mime.startsWith("audio/")->"Audio";mime.startsWith("text/")||mime.contains("sub")||mime.contains("ttml")->"Subtitle";else->"Track"}
                info["$kind · "+(i+1)]=description
                tracks.add(StreamInfo(i,mime,description))
            }
        }
    }
    if(duration>0)info["Duration"]=LibraryRules.clock(duration)
    if(info["Overall bit rate"].isNullOrBlank()&&duration>0&&size>0)info["Overall bit rate"]="≈ ${size*8/duration} kb/s"
    if(info["Container"].isNullOrBlank())info["Container"]=runCatching{ctx.contentResolver.getType(uri)}.getOrNull().orEmpty()
    info["URI"]=e.uri
    if(tracks.isEmpty())info["Track information"]="Unavailable for this format"
    val mp3=runCatching{
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any{
            it.isEncoder && it.supportedTypes.any{type->type.equals("audio/mpeg",true)}
        }
    }.getOrDefault(false)
    return MediaDetails(info,duration,tracks,mp3)
}

@JvmOverloads internal fun saveFrame(ctx:Context,e:Entry,time:Long,fd:FileDescriptor,codec:Bitmap.CompressFormat=Bitmap.CompressFormat.PNG){
    MediaMetadataRetriever().use{reader->
        reader.setDataSource(ctx,Uri.parse(e.uri))
        val frame=reader.getFrameAtTime(time*1000,MediaMetadataRetriever.OPTION_CLOSEST)
            ?:fail("Could not decode this frame. Try another time.")
        try{
            FileOutputStream(fd).use{
                if(!frame.compress(codec,if(codec==Bitmap.CompressFormat.JPEG)94 else 100,it))fail("Could not save the frame.")
            }
        }finally{frame.recycle()}
    }
}

private fun MediaExtractor.read(buffer:ByteBuffer):Int{
    if(sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED!=0)fail("Protected tracks cannot be exported.")
    if(sampleSize>buffer.capacity())fail("A media sample exceeds the export buffer.")
    buffer.clear()
    val size=readSampleData(buffer,0)
    if(size<=0)fail("A media sample is unreadable.")
    buffer.position(0);buffer.limit(size)
    return size
}

private fun FileChannel.send(buffer:ByteBuffer){
    while(buffer.hasRemaining()){
        checkRunning()
        if(write(buffer)<=0)fail("Could not write audio.")
    }
}

internal fun copyMp3(ctx:Context,e:Entry,t:StreamInfo,fd:FileDescriptor)=source(ctx,e){x->
    x.selectTrack(t.index)
    if(x.sampleTime<0)fail("The selected track is empty.")
    FileOutputStream(fd).use{out->
        val buffer=ByteBuffer.allocateDirect(256*1024)
        do{
            checkRunning()
            val size=x.read(buffer)
            if(size<4||buffer.get(0).toInt()!=-1||buffer.get(1).toInt() and 0xe6 != 0xe2)
                fail("The track does not contain standard MP3 frames.")
            out.channel.send(buffer)
        }while(x.advance())
    }
}

private data class Span(val start:Long,val end:Long)
private fun spans(video:MediaExtractor,range:Selection?):List<Span>{
    if(range==null)return listOf(Span(0,Long.MAX_VALUE))
    val start=range.start*1000
    val end=range.end*1000
    if(!range.remove){
        video.seekTo(start,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        return listOf(Span(video.sampleTime.coerceAtLeast(0),if(range.end==range.duration)Long.MAX_VALUE else end))
    }
    val spans=mutableListOf<Span>()
    if(start>0)spans.add(Span(0,start))
    if(end<range.duration*1000){
        video.seekTo(end,MediaExtractor.SEEK_TO_NEXT_SYNC)
        if(video.sampleTime>=end)spans.add(Span(video.sampleTime,Long.MAX_VALUE))
    }
    if(spans.isEmpty())fail("There is no keyframe after this cut. Try an earlier end.")
    return spans
}

/** Independent cursors avoid dropping the first video sync sample when audio seeks earlier. */
internal fun saveTracks(ctx:Context,e:Entry,fd:FileDescriptor,tracks:List<StreamInfo>,range:Selection?,web:Boolean=false){
    val output=if(web)MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
    val mux=MediaMuxer(fd,output)
    val inputs=mutableListOf<MediaExtractor>()
    try{
        val mapping=tracks.map{t->
            val x=MediaExtractor()
            inputs.add(x)
            x.setDataSource(ctx,Uri.parse(e.uri),null)
            x.selectTrack(t.index)
            val format=x.getTrackFormat(t.index)
            val rotation=format.getInteger(MediaFormat.KEY_ROTATION,0)
            if(rotation!=0 && !web)mux.setOrientationHint(rotation)
            try{mux.addTrack(format)}catch(_:IllegalArgumentException){
                fail("The output container cannot store "+t.mime+". Try another file.")
            }
        }
        val segments=spans(inputs.first(),range)
        val data=MediaCodec.BufferInfo()
        var buffer=ByteBuffer.allocateDirect(512*1024)
        var offset=0L
        val count=IntArray(tracks.size)
        mux.start()
        for(segment in segments){
            for(x in inputs){
                x.seekTo(segment.start,MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                while(x.sampleTime in 0 until segment.start){checkRunning();x.advance()}
            }
            if(range!=null && inputs[0].sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC==0)
                fail("No keyframe found at this cut.")
            val before=count[0]
            while(true){
                checkRunning()
                val i=inputs.indices.filter{inputs[it].sampleTime in segment.start until segment.end}
                    .minByOrNull{inputs[it].sampleTime}?:break
                val x=inputs[i]
                if(x.sampleSize>buffer.capacity()&&x.sampleSize<=32*1024*1024)buffer=ByteBuffer.allocateDirect(x.sampleSize.toInt())
                val size=x.read(buffer)
                val flags=if(x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC!=0)MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                data.set(0,size,offset+x.sampleTime-segment.start,flags)
                mux.writeSampleData(mapping[i],buffer,data)
                count[i]++
                x.advance()
            }
            if(count[0]==before)fail("The selection contains no playable samples.")
            if(segment.end!=Long.MAX_VALUE)offset+=segment.end-segment.start
        }
        if(count.any{it==0})fail("A selected track is empty in this range.")
        mux.stop()
    }finally{
        inputs.forEach{it.release()}
        mux.release()
    }
}

/** Decoded PCM is piped directly to Android's encoder, with no intermediate audio file. */
internal fun convertAudio(ctx:Context,e:Entry,track:StreamInfo,fd:FileDescriptor,mp3:Boolean){
    source(ctx,e){x->
        x.selectTrack(track.index)
        val sourceFormat=x.getTrackFormat(track.index)
        sourceFormat.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)
        val decoder=MediaCodec.createDecoderByType(track.mime)
        var encoder:AudioEncoder?=null
        try{
            decoder.configure(sourceFormat,null,null,0)
            decoder.start()
            val info=MediaCodec.BufferInfo()
            var fed=false
            var last=android.os.SystemClock.elapsedRealtime()
            while(true){
                checkRunning()
                if(!fed){
                    val input=decoder.dequeueInputBuffer(5000)
                    if(input>=0){
                        if(x.sampleTime<0){
                            decoder.queueInputBuffer(input,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed=true
                        }else{
                            val size=x.read(checkNotNull(decoder.getInputBuffer(input)))
                            decoder.queueInputBuffer(input,0,size,x.sampleTime,0)
                            x.advance()
                        }
                        last=android.os.SystemClock.elapsedRealtime()
                    }
                }
                val output=decoder.dequeueOutputBuffer(info,5000)
                if(output>=0){
                    try{
                        if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){
                            val format=decoder.getOutputFormat(output)
                            if(encoder==null){
                                encoder=AudioEncoder(fd,mp3)
                                encoder.start(format)
                            }
                            val pcm=checkNotNull(decoder.getOutputBuffer(output))
                            pcm.position(info.offset);pcm.limit(info.offset+info.size)
                            encoder.write(pcm,format)
                        }
                    }finally{decoder.releaseOutputBuffer(output,false)}
                    last=android.os.SystemClock.elapsedRealtime()
                    if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break
                }
                if(android.os.SystemClock.elapsedRealtime()-last>15000)fail("Audio decoder timed out.")
            }
            encoder?.finish()?:fail("No audio was decoded.")
        }finally{
            try{encoder?.close()}finally{decoder.release()}
        }
    }
}

private class AudioEncoder(fd:FileDescriptor,val mp3:Boolean){
    private val stream=if(mp3)FileOutputStream(fd) else null
    private val mux=if(mp3)null else MediaMuxer(fd,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private lateinit var codec:MediaCodec
    private val info=MediaCodec.BufferInfo()
    private var rate=0
    private var channels=0
    private var samples=0L
    private var target=-1
    private var frames=0
    private var last=android.os.SystemClock.elapsedRealtime()

    fun start(format:MediaFormat){
        channels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if(channels !in 1..6 || rate<=0 || mp3 && channels>2)fail("This encoder cannot handle the channel count or sample rate.")
        val mime=if(mp3)"audio/mpeg" else "audio/mp4a-latm"
        val out=MediaFormat.createAudioFormat(mime,rate,channels).apply{
            setInteger(MediaFormat.KEY_BIT_RATE,if(channels==1)64000 else 128000)
            if(!mp3)setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        }
        codec=MediaCodec.createEncoderByType(mime)
        codec.configure(out,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    private fun drain(wait:Long):Boolean{
        checkRunning()
        val index=codec.dequeueOutputBuffer(info,wait)
        if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && mux!=null){
            target=mux.addTrack(codec.outputFormat)
            mux.start()
        }else if(index>=0){
            try{
                if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){
                    val bytes=checkNotNull(codec.getOutputBuffer(index))
                    bytes.position(info.offset);bytes.limit(info.offset+info.size)
                    if(mux!=null)mux.writeSampleData(target,bytes,info) else stream!!.channel.send(bytes)
                    frames++
                }
            }finally{codec.releaseOutputBuffer(index,false)}
            last=android.os.SystemClock.elapsedRealtime()
            if(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)return true
        }
        if(android.os.SystemClock.elapsedRealtime()-last>15000)fail("Audio encoder timed out.")
        return false
    }

    private fun nextBuffer():Int{
        while(true){
            drain(0)
            val idx=codec.dequeueInputBuffer(5000)
            if(idx>=0){
                last=android.os.SystemClock.elapsedRealtime()
                return idx
            }
        }
    }

    fun write(pcm:ByteBuffer,format:MediaFormat){
        if(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=channels ||
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=rate ||
            format.getInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)!=AudioFormat.ENCODING_PCM_16BIT)
            fail("This track has an unsupported decoded audio format.")
        val frameSize=channels*2
        while(pcm.hasRemaining()){
            val idx=nextBuffer()
            val dest=checkNotNull(codec.getInputBuffer(idx))
            dest.clear()
            val count=minOf(dest.remaining(),pcm.remaining())/frameSize
            if(count==0)fail("Incomplete PCM audio frame.")
            val limit=pcm.limit()
            pcm.limit(pcm.position()+count*frameSize)
            dest.put(pcm)
            pcm.limit(limit)
            codec.queueInputBuffer(idx,0,count*frameSize,samples*1_000_000/rate,0)
            samples+=count
        }
    }

    fun finish(){
        codec.queueInputBuffer(nextBuffer(),0,0,samples*1_000_000/rate,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        while(!drain(10000))checkRunning()
        if(frames==0)fail("The encoder produced no audio.")
        mux?.stop()
    }

    fun close(){
        try{if(::codec.isInitialized)codec.release()}finally{mux?.release();stream?.close()}
    }
}
