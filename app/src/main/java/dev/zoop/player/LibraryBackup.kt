package dev.zoop.player

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.Base64

internal fun goodName(s:String)=s.isNotBlank() && s.length<=80 && s.none{
    it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069'
}

internal data class Restored(
    val settings:Map<String,Any>,
    val lists:Map<String,List<String>>,
    val favourites:Set<String>,
    val bookmarks:Map<String,Set<String>>,
    val missing:Int
)

/** Neither format can supply a new media URI. Resolve against the visible snapshot only. */
internal object LibraryBackup {
    const val LIMIT=4*1024*1024
    private const val VERSION="Zoop-1"
    private val toggles=setOf("quick.landscape","quick.portrait","auto","recursive","hidden","nomedia","wallPlayer","wallLibrary",
        "resume","autoNext","hide","hold","swipe","skip","captionBox","captionBold",
        "background","audioBackground","autoSubs","autoRotate","incognito","reduceMotion","captionSystem","status","remaining",
        "captionOutline","matchFps","fastSeek","edgeSafe","normalize","mono","eq","bass","virtual","music.eq","music.shuffle","1_artistGrid",
        "systemControls","autoPip","rememberBrightness","rememberSpeed","rememberRatio","rememberTracks","rememberBackground","tunneling",
        "seekSwipe","volumeSwipe","brightnessSwipe","showClock","showBattery","showSubs","embeddedStyles",
        "showMusic","resumeButton","showRecent","watchHistory","markLast")+
        listOf("grid","folderGrid","reverse","thumb","ext").flatMap{listOf("0_"+it,"1_"+it)}
    private val ranges=mapOf("0_sort" to 0..6,"1_sort" to 0..6,"0_size" to 0..2,"1_size" to 0..2,
        "orientationMode" to 0..4,"videoBrightness" to 2..100,"skipSeconds" to 1..120,"hideTicks" to 2..60,
        "previewMode" to 0..3,"newDays" to 0..30,"shotName" to 0..2,"shotFormat" to 0..2,
        "captionColor" to 0..3,"fontSize" to 10..36,
        "subtitleCenterX" to 0..10000,"subtitleCenterY" to 0..10000,
        "captionBottom" to 1..75,"decoder" to 0..3,"ratio" to -1..18,"shape" to 0..4,
        "captionFamily" to 0..3,"subEncoding" to 0..11,"endMode" to 0..4,"music.endMode" to 0..4,
        "balance" to -100..100,"bassAmount" to 0..1000,"spaceAmount" to 0..1000,
        "language" to 0..2,"0_length" to 0..3,"1_length" to 0..3,"0_quality" to 0..3,
        "wallX" to 0..10000,"wallY" to 0..10000,"wallZoom" to 100..400,"wallBlur" to 0..25,
        "theme" to 0..24,"folderStyle" to 0..1,"folderColor" to FolderColor.entries.indices,
        "accent" to 0..5,"skin" to 0..5,"opacity" to 0..100)+
        (0..31).associate{"band"+it to -1500..1500}+
        (0..9).associate{"music.band"+it to -24..24}+("music.preamp" to -24..24)
    private val control=Regex("""control\.(portrait|landscape)\.([A-Z_]+)\.(point|visible)""")
    private fun validate(key:String,value:String):Any?{
        if(key in toggles)return value.toBooleanStrictOrNull()
        if(key=="speed"||key=="holdRate")return value.toIntOrNull()?.takeIf{
            PlaybackRules.validSpeed(it,key=="holdRate")
        }
        ranges[key]?.let{range->return value.toIntOrNull()?.takeIf{it in range}}
        val fields=control.matchEntire(key)?.groupValues?:return null
        if(Key.entries.none{it.name==fields[2]} || value.length>64)return null
        if(fields[3]=="visible")return value.takeIf{it.toBooleanStrictOrNull()!=null}
        val parts=value.split(',')
        return value.takeIf{parts.size==2 && parts.all{v->v.toFloatOrNull()?.let{it in 0f..1f}==true}}
    }
    private fun keys(entries:List<Entry>):Map<String,String>{
        val digest=MessageDigest.getInstance("SHA-256")
        val encoder=Base64.getEncoder()
        return entries.associate{it.uri to encoder.encodeToString(digest.digest(it.uri.toByteArray()))}
    }
    fun encode(entries:List<Entry>,prefs:Map<String,*>,lists:List<Playlist>):ByteArray{
        val ids=keys(entries)
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use{out->
            out.writeUTF(VERSION)
            val settings=prefs.filter{(k,v)->(v is Boolean || v is Int || v is String) && validate(k,v.toString())!=null}
            out.writeInt(settings.size)
            settings.forEach{(k,v)->out.writeUTF(k);out.writeUTF(v.toString())}
            require(lists.size<=2000)
            out.writeInt(lists.size)
            lists.forEach{list->
                out.writeUTF(list.name)
                val items=list.items.mapNotNull(ids::get)
                out.writeInt(items.size)
                items.forEach{out.writeUTF(it)}
                require(bytes.size()<=LIMIT)
            }
            val saved=ids.keys.filter{prefs["fav:"+it]==true || prefs["marks:"+it] is Set<*>}
            out.writeInt(saved.size)
            saved.forEach{uri->
                out.writeUTF(ids.getValue(uri))
                out.writeBoolean(prefs["fav:"+uri]==true)
                val times=(prefs["marks:"+uri] as? Set<*>).orEmpty().mapNotNull{it.toString().toLongOrNull()?.takeIf{it>=0}}
                out.writeInt(times.size)
                times.forEach(out::writeLong)
                require(bytes.size()<=LIMIT)
            }
        }
        return bytes.toByteArray()
    }
    fun decode(bytes:ByteArray,entries:List<Entry>):Restored {
        require(bytes.size<=LIMIT)
        val available=keys(entries).entries.associate{it.value to it.key}
        val settings=mutableMapOf<String,Any>()
        val lists=linkedMapOf<String,List<String>>()
        val fav=mutableSetOf<String>()
        val marks=mutableMapOf<String,Set<String>>()
        var missing=0
        DataInputStream(bytes.inputStream()).use{input->
            fun count(max:Int)=input.readInt().also{require(it in 0..max)}
            fun resolve():String?{
                val id=input.readUTF()
                require(id.length==44)
                return available[id]?:run{missing++;null}
            }
            require(input.readUTF()==VERSION)
            repeat(count(512)){
                val k=input.readUTF()
                val v=input.readUTF()
                require(k.length<=80 && v.length<=64 && k !in settings)
                settings[k]=requireNotNull(validate(k,v))
            }
            repeat(count(2000)){
                val name=input.readUTF()
                require(goodName(name) && name !in lists)
                val items=linkedSetOf<String>()
                repeat(count(LIMIT/46)){resolve()?.let{items.add(it)}}
                lists[name]=items.toList()
            }
            repeat(count(LIMIT/46)){
                val uri=resolve()
                val star=input.readBoolean()
                val times=mutableSetOf<String>()
                repeat(count(LIMIT/8)){
                    val at=input.readLong()
                    require(at>=0)
                    if(uri!=null)times.add(at.toString())
                }
                if(uri!=null){
                    if(star)fav.add(uri)
                    if(times.isNotEmpty())marks[uri]=times
                }
            }
            require(input.read()==-1)
        }
        return Restored(settings,lists,fav,marks,missing)
    }
    fun m3u(entries:List<Entry>):ByteArray {
        val out=StringBuilder("#EXTM3U\n")
        for(e in entries){
            require(e.uri.startsWith("content://") && e.uri.none{it.isISOControl()})
            out.append("#EXTINF:-1,").append(e.name.filterNot{it.isISOControl()}).append('\n')
                .append(e.uri).append('\n')
            require(out.length<=LIMIT)
        }
        return out.toString().toByteArray().also{require(it.size<=LIMIT)}
    }
    fun readM3u(bytes:ByteArray,entries:List<Entry>):Pair<List<String>,Int>{
        require(bytes.size<=LIMIT)
        val byUri=entries.associateBy{it.uri}
        fun unique(key:(Entry)->String)=entries.groupBy(key).mapValues{it.value.singleOrNull()?.uri}
        val names=unique{it.name}
        val paths=unique{it.folder+"/"+it.name}
        val matched=linkedSetOf<String>()
        var skipped=0
        bytes.decodeToString(throwOnInvalidSequence=true).removePrefix("\uFEFF").lineSequence().forEach{line->
            val raw=line.trim()
            if(raw.isEmpty() || raw.startsWith('#'))return@forEach
            val path=raw.removePrefix("file://").replace('\\','/')
            val name=path.substringAfterLast('/')
            val parent=path.substringBeforeLast('/',"").substringAfterLast('/')
            val uri=when{
                raw in byUri->raw
                "://" in path || path.startsWith("//")->null
                else->paths[parent+"/"+name]?:names[name]
            }
            if(uri!=null)matched.add(uri) else skipped++
        }
        return matched.toList() to skipped
    }
}
