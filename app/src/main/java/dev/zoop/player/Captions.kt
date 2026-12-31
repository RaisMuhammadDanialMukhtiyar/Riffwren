package dev.zoop.player

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.MediaStore
import android.widget.TextView
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.Locale
import kotlin.math.roundToLong

internal class CaptionLabel(c:Context):TextView(c){
    var edge:Int?=null
    override fun onDraw(canvas:Canvas){
        edge?.let{outline->
            val original=textColors
            paint.style=Paint.Style.STROKE
            paint.strokeWidth=textSize*.12f
            paint.strokeJoin=Paint.Join.ROUND
            // Draw the existing layout directly so the outline doesn't invalidate the view.
            val layout=layout?:return@let
            val save=canvas.save()
            canvas.translate(compoundPaddingLeft.toFloat(),extendedPaddingTop.toFloat())
            paint.color=outline
            layout.draw(canvas)
            paint.style=Paint.Style.FILL
            paint.color=original.defaultColor
            canvas.restoreToCount(save)
        }
        super.onDraw(canvas)
    }
}

internal object Captions {
    val charsets=listOf("Automatic","UTF-8","UTF-16","UTF-16LE","windows-1256","windows-1252","windows-1251","Shift_JIS","GB18030","Big5","EUC-KR","ISO-8859-1")
    private val extensions=listOf("srt","vtt","ass","ssa","sub","ttml","dfxp")
    private const val MAX=6*1024*1024
    data class Source(val uri:Uri,val type:CaptionType)
    data class Prepared(val file:File,val source:Source,val encoding:String)
    fun sibling(resolver:ContentResolver,e:Entry,lyrics:Boolean=false):Source?{
        val uri=Uri.parse(e.uri)
        val stem=e.name.substringBeforeLast('.')
        fun matches(name:String)=name.substringBeforeLast('.').equals(stem,true) &&
            (if(lyrics)name.endsWith(".lrc",true) else name.substringAfterLast('.').lowercase(Locale.ROOT) in extensions)
        if(uri.scheme=="file"){
            val path=uri.path?:return null
            val file=File(path).parentFile?.listFiles()?.firstOrNull{matches(it.name)&&it.isFile}?:return null
            return Source(Uri.fromFile(file),PlaybackRules.captionType(file.name,""))
        }else if(Docs.isTreeUri(uri)){
            val doc=Docs.getDocumentId(uri)
            val parent=doc.substringBeforeLast('/',Docs.getTreeDocumentId(uri))
            val children=Docs.buildChildDocumentsUriUsingTree(uri,parent)
            resolver.query(children,arrayOf(Docs.Document.COLUMN_DOCUMENT_ID,Docs.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use{cursor->
                while(cursor.moveToNext()){
                    val name=cursor.getString(1)?:continue
                    if(matches(name))return Source(Docs.buildDocumentUriUsingTree(uri,cursor.getString(0)),PlaybackRules.captionType(name,""))
                }
            }
        }else if(uri.authority==MediaStore.AUTHORITY){
            val path=resolver.query(uri,arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),null,null,null)?.use{
                if(it.moveToFirst())it.getString(0)else null
            }?:return null
            val files=MediaStore.Files.getContentUri(MediaStore.getVolumeName(uri))
            resolver.query(files,arrayOf("_id","_display_name"),"relative_path = ?",arrayOf(path),null)?.use{cursor->
                while(cursor.moveToNext()){
                    val name=cursor.getString(1)?:continue
                    if(matches(name))return Source(ContentUris.withAppendedId(files,cursor.getLong(0)),PlaybackRules.captionType(name,""))
                }
            }
        }
        return null
    }

    fun prepare(c:Context,source:Source,charset:Int,fps:Float):Prepared{
        val bytes=c.contentResolver.openInputStream(source.uri)?.use{it.readNBytes(MAX+1)}?:error("Can't open subtitle file")
        require(bytes.isNotEmpty()&&bytes.size<=MAX){"Select a non-empty subtitle file up to 6 MB"}
        val (text,encoding)=decode(bytes,charset)
        require('\u0000' !in text){"Choose a text subtitle file. Bitmap SUB files need a separate converter."}
        val content=if(source.type==CaptionType.SRT&&text.trimStart().startsWith("{"))
            microDvd(text,fps) else text
        val file=File.createTempFile("sub-",".txt",c.cacheDir)
        try{
            file.writeText(content)
            return Prepared(file,source,encoding)
        }catch(e:Exception){file.delete();throw e}
    }
    fun decode(bytes:ByteArray,choice:Int):Pair<String,String>{
        fun read(name:String)=bytes.toString(Charset.forName(name)).removePrefix("\uFEFF") to name
        if(choice in 1..charsets.lastIndex)return read(charsets[choice])
        if(bytes.size>=2&&((bytes[0].toInt()==-1&&bytes[1].toInt()==-2)||
            (bytes[0].toInt()==-2&&bytes[1].toInt()==-1)))return read("UTF-16")
        try{
            val text=Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            return text.removePrefix("\uFEFF") to "UTF-8"
        }catch(_:java.nio.charset.CharacterCodingException){}
        // Distinguish Arabic words from western text containing occasional accented letters.
        val arabic=read("windows-1256")
        return if(Regex("[\\u0621-\\u064A]{3}").containsMatchIn(arabic.first))arabic else read("windows-1252")
    }
    fun microDvd(text:String,fallback:Float):String{
        val syntax=Regex("""\{(\d+)}\{(\d+)}(.*)""")
        var fps=if(fallback in 1f..240f)fallback else 25f
        var count=0
        fun time(frame:String):String{
            val ms=(frame.toLong()*1000.0/fps).roundToLong()
            return String.format(Locale.ROOT,"%02d:%02d:%02d,%03d",ms/3600000,ms/60000%60,ms/1000%60,ms%1000)
        }
        return buildString{
            text.lineSequence().forEach{line->
                val (start,end,body)=syntax.matchEntire(line.trim())?.destructured?:return@forEach
                val rate=body.toFloatOrNull()
                if(count==0&&start==end&&rate!=null&&rate in 1f..240f)fps=rate
                else{
                    appendLine(++count)
                    appendLine(time(start)+" --> "+time(end))
                    appendLine(body.replace('|','\n'))
                    appendLine()
                }
            }
            require(count>0){"No MicroDVD subtitle frames found"}
        }
    }
}
