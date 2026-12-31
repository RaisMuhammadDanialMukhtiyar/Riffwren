package dev.zoop.player

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Embedded chapters only. Nonseekable documents and unsupported layouts have no chapter list. */
object Chapters {
    fun read(context:Context,uri:Uri):List<Pair<Long,String>>{
        if(uri.scheme!="content" && uri.scheme!="file")return emptyList()
        return try{
            context.contentResolver.openAssetFileDescriptor(uri,"r")?.use{asset->
                FileInputStream(asset.fileDescriptor).use{stream->
                    val size=stream.channel.size()-asset.startOffset
                    val available=asset.declaredLength.takeIf{it>=0}?.coerceAtMost(size)?:size
                    parse(stream.channel,asset.startOffset,available)
                }
            }.orEmpty()
        }catch(_:Exception){emptyList()}
    }

    internal fun parse(channel:FileChannel,offset:Long,length:Long):List<Pair<Long,String>> = try{
        require(offset>=0 && length>=8 && length<=channel.size()-offset)
        Reader(channel,offset,length).read()
    }catch(_:Exception){emptyList()}

    // Keep parsing independent of file size. Jump past video payloads via their declared lengths.
    private class Reader(val channel:FileChannel,val base:Long,val length:Long){
        private val cache=ByteBuffer.allocate(4096)
        private var page=-4096L
        private var reads=2048
        private var nodes=32768

        private fun byte(at:Long):Int{
            require(at in 0 until length)
            if(at<page || at-page>=cache.limit()){
                require(--reads>=0 && !Thread.currentThread().isInterrupted)
                page=at
                cache.clear()
                cache.limit(minOf(cache.capacity().toLong(),length-at).toInt())
                require(channel.read(cache,base+at)>0)
                cache.flip()
            }
            return cache.get((at-page).toInt()).toInt() and 255
        }

        // [start,end) is always the payload, excluding the enclosing header.
        private inner class Part(val kind:Int,val start:Long,val end:Long){
            val size get()=end-start
            fun uint(off:Long,n:Int=4):Long{
                require(n in 1..8 && off>=0 && off<=size-n)
                var value=0L
                repeat(n){value=(value shl 8) or byte(start+off+it).toLong()}
                require(value>=0)
                return value
            }
            fun number()=uint(0,size.coerceAtMost(9).toInt())
            fun text(off:Long,count:Int):String{
                require(count in 0..4096 && off>=0 && off<=size-count)
                val bytes=ByteArray(count){byte(start+off+it).toByte()}
                val utf16=count>=2 && ((bytes[0]==(-2).toByte()&&bytes[1]==(-1).toByte()) ||
                    (bytes[0]==(-1).toByte()&&bytes[1]==(-2).toByte()))
                return bytes.toString(if(utf16)Charsets.UTF_16 else Charsets.UTF_8)
                    .removePrefix("\uFEFF").filterNot{it.isISOControl()}.trim().take(512)
            }
            fun boxes()=sequence{
                var p=0L
                while(p<=size-8){
                    require(--nodes>=0)
                    val small=uint(p)
                    val code=uint(p+4).toInt()
                    val bytes=when(small){0L->size-p;1L->uint(p+8,8);else->small}
                    val header=if(small==1L)16L else 8L
                    require(bytes>=header && bytes<=size-p)
                    yield(Part(code,start+p+header,start+p+bytes))
                    p+=bytes
                }
            }
            fun child(type:String)=boxes().firstOrNull{it.kind==fourcc(type)}
            fun required(type:String)=requireNotNull(child(type))

            private fun width(pos:Long):Int{
                val marker=uint(pos,1).toInt()
                require(marker>0)
                return Integer.numberOfLeadingZeros(marker)-23
            }
            fun elements(from:Long=0L)=sequence{
                var p=from
                while(p<size){
                    require(--nodes>=0)
                    val idBytes=width(p)
                    require(idBytes<=4)
                    val id=uint(p,idBytes).toInt()
                    p+=idBytes
                    val sizeBytes=width(p)
                    val mask=(1L shl (sizeBytes*7))-1
                    val encoded=uint(p,sizeBytes) and mask
                    p+=sizeBytes
                    val count=if(encoded==mask)size-p else encoded
                    require(count<=size-p)
                    yield(Part(id,start+p,start+p+count))
                    p+=count
                }
            }
        }

        private val file=Part(0,0,length)
        fun read():List<Pair<Long,String>>{
            val result=if(file.uint(0)==0x1a45dfa3L)matroska() else mp4()
            return result.sortedBy{it.first}.distinctBy{it.first}.mapIndexed{i,(time,title)->
                time to title.ifBlank{"Chapter "+(i+1)}
            }
        }

        private fun fourcc(text:String)=text.fold(0){acc,char->(acc shl 8) or char.code}
        private fun Part.isType(type:String)=kind==fourcc(type)

        private fun mp4():List<Pair<Long,String>>{
            val top=file.boxes().toList()
            val movie=top.firstOrNull{it.isType("moov")}?:return emptyList()
            val list=movie.child("udta")?.child("chpl")?:movie.child("chpl")
            if(list!=null){
                val chapters=runCatching{nero(list)}.getOrNull()
                if(!chapters.isNullOrEmpty())return chapters
            }
            val tracks=movie.boxes().filter{it.isType("trak")}.take(128).toList()
            val references=mutableSetOf<Long>()
            for(track in tracks){
                val ids=track.child("tref")?.child("chap")?:continue
                require(ids.size<=512)
                for(pos in 0L until ids.size step 4)references.add(ids.uint(pos))
            }
            if(references.isEmpty())return emptyList()
            val payloads=top.filter{it.isType("mdat")}.take(256)
            for(track in tracks){
                val header=track.child("tkhd")?:continue
                if(header.idOrTimescale() !in references)continue
                val chapters=quickTime(movie,track,payloads)
                if(chapters.isNotEmpty())return chapters
            }
            return emptyList()
        }

        private fun nero(list:Part):List<Pair<Long,String>>{
            var p=if(list.uint(0,1)==0L)4L else 8L
            val count=list.uint(p++,1).toInt()
            return List(count){
                val time=list.uint(p,8)/10_000
                p+=8
                val n=list.uint(p++,1).toInt()
                val title=list.text(p,n)
                p+=n
                time to title
            }
        }

        // tkhd.track_ID, mdhd.timescale and mvhd.timescale follow creation and modification dates.
        private fun Part.idOrTimescale()=uint(if(uint(0,1)==1L)20L else 12L)
        private fun millis(ticks:Long,scale:Long):Long{
            require(scale>0 && ticks in 0..Long.MAX_VALUE/1000)
            return ticks*1000/scale
        }

        private fun initialEdit(movie:Part,track:Part,rate:Long):Long{
            val edits=track.child("edts")?.child("elst")?:return 0
            val width=if(edits.uint(0,1)==1L)8 else 4
            val count=edits.uint(4)
            var shift=0L
            for(i in 0L until minOf(count,2L)){
                val pos=8L+i*(width*2+4)
                val empty=(0 until width).all{edits.uint(pos+width+it,1)==255L}
                if(!empty)return shift-millis(edits.uint(pos+width,width),rate)
                shift+=millis(edits.uint(pos,width),movie.required("mvhd").idOrTimescale())
            }
            return shift
        }

        private fun quickTime(movie:Part,track:Part,payloads:List<Part>):List<Pair<Long,String>>{
            val media=track.required("mdia")
            val rate=media.required("mdhd").idOrTimescale()
            val shift=initialEdit(movie,track,rate)
            val table=media.required("minf").required("stbl")
            val kind=table.required("stsd").uint(12).toInt()
            if(kind!=fourcc("text") && kind!=fourcc("tx3g"))return emptyList()
            val sizes=table.required("stsz")
            val fixed=sizes.uint(4)
            val samples=sizes.uint(8)
            require(samples in 1..4096)
            val stts=table.required("stts")
            val times=mutableListOf<Long>()
            var ticks=0L
            val runs=stts.uint(4)
            require(runs in 1..samples)
            for(run in 0L until runs){
                val count=stts.uint(8+run*8)
                val delta=stts.uint(12+run*8)
                require(count in 1..samples-times.size)
                repeat(count.toInt()){
                    times.add((millis(ticks,rate)+shift).coerceAtLeast(0))
                    ticks+=delta
                }
            }
            require(times.size.toLong()==samples)
            val offsets=table.child("co64")?:table.required("stco")
            val width=if(offsets.isType("co64"))8 else 4
            val chunks=offsets.uint(4)
            val mapping=table.required("stsc")
            val entries=mapping.uint(4)
            require(chunks in 1..samples && entries in 1..chunks && mapping.uint(8)==1L)
            val result=mutableListOf<Pair<Long,String>>()
            var entry=0L
            for(chunk in 1..chunks){
                if(entry+1<entries && mapping.uint(8+(entry+1)*12)==chunk)entry++
                val count=mapping.uint(12+entry*12)
                require(count in 1..samples-result.size)
                var start=offsets.uint(8+(chunk-1)*width,width)
                repeat(count.toInt()){
                    val index=result.size
                    val bytes=if(fixed>0)fixed else sizes.uint(12+index*4L)
                    require(bytes>=2 && payloads.any{start>=it.start && start<=it.end-bytes})
                    val sample=Part(0,start,start+bytes)
                    val title=sample.text(2,sample.uint(0,2).toInt())
                    result.add(times[index] to title)
                    start+=bytes
                }
            }
            require(result.size==times.size)
            return result
        }

        private fun matroska():List<Pair<Long,String>>{
            val segment=file.elements().firstOrNull{it.kind==0x18538067}?:return emptyList()
            // SeekHead entries are relative to the Segment payload, not to the file start.
            for(element in segment.elements()){
                when(element.kind){
                    0x1043A770->return edition(element)
                    0x114D9B74->{
                        for(seek in element.elements().filter{it.kind==0x4DBB}){
                            val fields=seek.elements().toList()
                            if(fields.firstOrNull{it.kind==0x53AB}?.number()!=0x1043A770L)continue
                            val offset=fields.firstOrNull{it.kind==0x53AC}?.number()?:continue
                            val target=segment.elements(offset).firstOrNull()
                            if(target?.kind==0x1043A770)return edition(target)
                        }
                    }
                }
            }
            return emptyList()
        }

        private fun edition(chapters:Part):List<Pair<Long,String>>{
            var chosen:List<Part>?=null
            for(edition in chapters.elements().filter{it.kind==0x45B9}){
                val parts=edition.elements().toList()
                if(parts.any{it.kind==0x45BD && it.number()!=0L})continue
                if(chosen==null)chosen=parts
                if(parts.any{it.kind==0x45DB && it.number()!=0L}){chosen=parts;break}
            }
            val result=mutableListOf<Pair<Long,String>>()
            fun add(atom:Part,depth:Int){
                require(depth<=12 && result.size<4096)
                val parts=atom.elements().toList()
                if(parts.any{it.kind==0x4598 && it.number()==0L || it.kind==0x6E67})return
                val time=parts.firstOrNull{it.kind==0x91}?.number()
                if(time!=null && parts.none{it.kind==0x98 && it.number()!=0L}){
                    val display=parts.firstOrNull{it.kind==0x80}
                    val name=display?.elements()?.firstOrNull{it.kind==0x85}
                    result.add(time/1_000_000 to name?.text(0,name.size.coerceAtMost(4096).toInt()).orEmpty())
                }
                parts.filter{it.kind==0xB6}.forEach{add(it,depth+1)}
            }
            chosen.orEmpty().filter{it.kind==0xB6}.forEach{add(it,0)}
            return result
        }
    }
}
