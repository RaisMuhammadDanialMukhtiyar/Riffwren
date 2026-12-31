@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.widget.ScrollView
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.extractor.text.DefaultSubtitleParserFactory

internal object Lyrics {
    data class Line(val ms:Long,val text:String)
    private val stamp=Regex("""\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?]""")
    private val offset=Regex("""(?i)\[offset:\s*([+-]?\d{1,7})]""")
    fun parse(value:String):List<Line>{
        if(value.length>256*1024)return emptyList()
        val result=mutableListOf<Line>()
        val shift=offset.find(value)?.groupValues?.get(1)?.toLongOrNull()?:0L
        for(line in value.lineSequence()){
            val words=stamp.replace(line,"").trim()
            if(words.isEmpty()||words.startsWith("[")&&words.endsWith("]"))continue
            val tags=stamp.findAll(line).take(32).toList()
            if(tags.isEmpty())result.add(Line(-1,words))
            for(tag in tags){
                val (m,s,part)=tag.destructured
                result.add(Line((m.toLong()*60000+s.toLong()*1000+part.padEnd(3,'0').toLong()-shift).coerceAtLeast(0),words))
            }
            if(result.size>4096)return emptyList()
        }
        return if(result.any{it.ms>=0})result.filter{it.ms>=0}.sortedBy{it.ms} else result
    }
    private fun uslt(bytes:ByteArray):String?{
        if(bytes.size !in 6..262144)return null
        val code=bytes[0].toInt()
        val encoding=listOf(Charsets.ISO_8859_1,Charsets.UTF_16,Charsets.UTF_16BE,Charsets.UTF_8).getOrNull(code)?:return null
        val step=if(code in 1..2)2 else 1
        var i=4 // text encoding and three language bytes
        while(i+step<=bytes.size){
            if(bytes[i].toInt()==0&&(step==1||bytes[i+1].toInt()==0)){
                i+=step
                return String(bytes,i,bytes.size-i,encoding).trim('\u0000','\uFEFF')
            }
            i+=step
        }
        return null
    }
    fun metadata(tags:Metadata?):List<Line>{
        if(tags==null)return emptyList()
        for(i in 0 until tags.length()){
            val value=when(val item=tags[i]){
                is BinaryFrame->if(item.id=="USLT"||item.id=="ULT")uslt(item.data)else null
                is VorbisComment->item.value.takeIf{item.key.uppercase() in listOf("LYRICS","UNSYNCEDLYRICS","SYNCEDLYRICS")}
                is TextInformationFrame->item.values.joinToString("\n").takeIf{
                    item.id=="USLT"||item.id=="©lyr"||item.description.equals("lyrics",true)}
                else->null
            }?:continue
            parse(value).takeIf{it.isNotEmpty()}?.let{return it}
        }
        return emptyList()
    }
    fun load(app:Context,entry:Entry,encoding:Int):List<Line>{
        val resolver=app.contentResolver
        for(lrc in listOf(true,false)){
            val source=Captions.sibling(resolver,entry,lrc)?:continue
            val data=resolver.openInputStream(source.uri)?.use{it.readNBytes(262145)}?:continue
            if(data.size>262144)continue
            val text=Captions.decode(data,encoding).first
            if(lrc){
                parse(text).takeIf{it.isNotEmpty()}?.let{return it}
                continue
            }
            val bytes=text.toByteArray()
            val format=Format.Builder().setSampleMimeType(source.type.mime()).build()
            val timeline=DefaultSubtitleParserFactory().create(format).parseToLegacySubtitle(bytes,0,bytes.size)
            return (0 until minOf(4096,timeline.eventTimeCount)).mapNotNull{i->
                val t=timeline.getEventTime(i)
                val words=timeline.getCues(t).mapNotNull{it.text}.joinToString("\n")
                if(words.isBlank())null else Line(t/1000,words)
            }
        }
        return emptyList()
    }

    fun show(watch:Watch,lines:List<Line>,live:()->String){
        val a=watch.a
        val uri=watch.now.uri
        a.sheet("Lyrics"){
            val text=a.label("",18).apply{gravity=Gravity.CENTER;pad(12,20);setLineSpacing(a.dp(6).toFloat(),1.1f)}
            put(text)
            val content=SpannableStringBuilder()
            val starts=lines.map{line->
                val index=content.length
                content.append(line.text).append("\n\n")
                index
            }
            text.text=content
            val timed=lines.firstOrNull()?.ms?.let{it>=0}==true
            val sheet=a.dialog
            var current=-2
            text.post(object:Runnable{
                override fun run(){
                    if(!text.isAttachedToWindow||sheet!==a.dialog)return
                    if(watch.now.uri!=uri||a.session!==watch){sheet?.dismiss();return}
                    if(lines.isEmpty()){
                        val value=live().ifBlank{"♪"}
                        if(text.text.toString()!=value)text.text=value
                    }else if(timed){
                        val at=watch.position
                        val index=lines.indexOfLast{it.ms<=at}
                        if(current!=index){
                            current=index
                            content.clearSpans()
                            if(index>=0){
                                val start=starts[index]
                                val end=start+lines[index].text.length
                                content.setSpan(ForegroundColorSpan(a.accent),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                content.setSpan(StyleSpan(Typeface.BOLD),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                            text.text=content
                            text.post{
                                val scroll=text.parent?.parent as? ScrollView?:return@post
                                val layout=text.layout?:return@post
                                val line=layout.getLineForOffset(starts.getOrNull(index)?:0)
                                val target=(layout.getLineTop(line)-scroll.height/3).coerceAtLeast(0)
                                if(!a.moves||kotlin.math.abs(scroll.scrollY-target)>scroll.height)scroll.scrollTo(0,target)
                                else scroll.smoothScrollTo(0,target)
                            }
                        }
                    }
                    text.postDelayed(this,if(timed||lines.isEmpty())150 else 600)
                }
            })
        }
    }
}
