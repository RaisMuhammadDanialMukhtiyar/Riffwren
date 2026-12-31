package dev.zoop.player

import java.util.Locale

enum class CaptionType { VTT, SSA, TTML, SRT }

object PlaybackRules {
    fun captionType(name:String, mime:String): CaptionType {
        return when(name.substringAfterLast('.', "").lowercase(Locale.ROOT)){
            "vtt" -> CaptionType.VTT
            "ssa","ass" -> CaptionType.SSA
            "ttml","xml","dfxp" -> CaptionType.TTML
            "srt" -> CaptionType.SRT
            else -> when(mime.substringBefore(';').lowercase(Locale.ROOT)){
                "text/vtt" -> CaptionType.VTT
                "text/x-ssa","text/x-ass","application/x-ass","application/x-ssa" -> CaptionType.SSA
                "application/ttml+xml" -> CaptionType.TTML
                else -> CaptionType.SRT
            }
        }
    }
    fun positionAfterMove(current:Int,from:Int,to:Int) = when {
        current==from -> to
        from<current && current<=to -> current-1
        to<=current && current<from -> current+1
        else -> current
    }
    // Old settings, backups and per-file values store quarter steps (1..16).
    // New values are percentages, whose range never overlaps the old format.
    fun validSpeed(value:Int,hold:Boolean)=value in (if(hold)2 else 1)..16 ||
        value in (if(hold)50 else 25)..400 && value%5==0
    fun speedPercent(value:Int,hold:Boolean=false)=when{
        !validSpeed(value,hold)->if(hold)200 else 100
        value<=16->value*25
        else->value
    }
    fun holdRate(initial:Int,deltaSteps:Int)=(initial+deltaSteps*5).coerceIn(50,400)/100f
    // A full-height drag covers 84 percentage points. Pause at the hardware ceiling
    // for another 12% of the screen before stepping through the boost range.
    fun volumeSwipe(start:Int,travel:Float):Int {
        val delta=travel*84f
        val value=start+delta
        if(value<=100f)return kotlin.math.round(value+if(start>100)5f else 0f).toInt().coerceIn(0,100)
        val overshoot=value-100f-if(start<=100)10f else 0f
        val steps=kotlin.math.round(overshoot/7f)
        return 100+steps.toInt().coerceIn(0,14)*7
    }
    // Linear through the quiet range, with a continuous soft knee for boosted peaks.
    fun boosted(sample:Short,scale:Float):Short {
        if(scale<=1f)return amplify(sample,scale)
        val x=sample*scale
        val over=kotlin.math.abs(x)-24576f
        if(over<=0)return x.toInt().toShort()
        val peak=(24576f+8190f*over/(8190f+over)).toInt()
        return (if(x<0)-peak else peak).toShort()
    }
    // Preserve saved IDs from earlier versions. Removed presets fall back to Fit.
    val ratios=linkedMapOf(0 to "Fit",1 to "Fill",2 to "Original",3 to "16:9",5 to "4:3",11 to "21:9")
    fun initialRatio(saved:Int)=if(saved in ratios)saved else 0
    fun nextRatio(mode:Int)=ratios.keys.elementAt((ratios.keys.indexOf(mode)+1)%ratios.size)
    fun amplify(sample:Short, factor:Float) =
        (sample*factor).toInt().coerceIn(-32768,32767).toShort()
}

data class Entry @JvmOverloads constructor(
    val uri:String, val name:String, val folder:String, val parent:String,
    val audio:Boolean, val modified:Long=0, val bytes:Long=0, val source:String="",
    val lengthMs:Long=0, val pixels:Int=0, val discoveredAt:Long=0,
    // Null means the tags have not been read. Empty means no usable artist tag.
    val artist:String?=null,
    // Display width divided by height after rotation. Zero means unknown.
    val displayRatio:Float=0f
) {
    val artistName get()=artist?.takeIf{it.isNotBlank()}?:"Unknown artist"
    val artistKey get()=artistName.lowercase(Locale.ROOT)
    val title get() = name.substringBeforeLast('.').replace('_',' ').ifBlank { name }
    val sortName by lazy(LazyThreadSafetyMode.NONE){LibraryRules.natural(name)}
    val ext get() = name.substringAfterLast('.', "").uppercase(Locale.ROOT)
    val size get() = when {
        bytes > 1_073_741_824 -> "%.1f GB".format(bytes / 1073741824.0)
        bytes >= 1048576 -> "%.1f MB".format(bytes / 1048576.0)
        bytes >= 1024 -> "${bytes / 1024} KB"
        bytes > 0 -> "$bytes B"
        else -> ""
    }
}

object LibraryRules {
    // MediaStore's video scanner stores the retriever's dimensions and rotation separately.
    fun displayRatio(width:Int,height:Int,rotation:Int):Float {
        if(width<=0||height<=0)return 0f
        return when(rotation%180){
            0->width.toFloat()/height
            90,-90->height.toFloat()/width
            else->0f
        }
    }
    private val video = "mp4 m4v avi mkv mov webm mpeg mpg ts mts m2ts 3gp 3g2 flv vob ogv ogm wmv asf hevc h264 h265 mxf divx f4v m2v".split(' ').toSet()
    private val sound = "ogg oga opus mp3 mp2 m4a m4b aac ac3 eac3 dts flac alac aif aiff wav wma amr mid midi mka ape".split(' ').toSet()
    fun kind(name:String,mime:String): Int = when {
        mime.startsWith("video/") -> 0
        mime.startsWith("audio/") -> 1
        name.substringAfterLast('.',"").lowercase(Locale.ROOT) in video -> 0
        name.substringAfterLast('.',"").lowercase(Locale.ROOT) in sound -> 1
        else -> -1
    }
    fun artistTag(artist:String?,albumArtist:String?):String =
        sequenceOf(artist,albumArtist).filterNotNull().map{it.trim()}
            .firstOrNull{it.isNotEmpty()&&!it.equals("<unknown>",true)}.orEmpty()
    private val numbers = Regex("[0-9]+")
    fun natural(name:String) = numbers.replace(name.lowercase(Locale.ROOT)) { it.value.padStart(14,'0') }
    fun matches(pixels:Int,ms:Long,resolution:Int,duration:Int):Boolean {
        val quality=when(resolution){1->pixels>=720;2->pixels>=1080;3->pixels>=2160;else->true}
        return quality && when(duration){
            1->ms in 1L until 600_000L
            2->ms in 600_000L until 3_600_000L
            3->ms>=3_600_000L
            else->true
        }
    }
    fun sort(rows:List<Entry>, by:Int, reverse:Boolean,duration:(Entry)->Long={it.lengthMs},seen:(Entry)->Long={0L}):List<Entry> {
        val cmp = when(by){
            1 -> compareByDescending<Entry> { it.modified }
            2 -> compareByDescending<Entry> { it.bytes }
            3 -> compareBy<Entry> { it.ext }
            4 -> compareBy<Entry> { it.parent }
            5 -> compareByDescending<Entry>(duration)
            6 -> compareByDescending<Entry>(seen)
            else -> compareBy<Entry> { it.sortName }
        }.thenBy { it.sortName }
        return rows.sortedWith(if(reverse)cmp.reversed() else cmp)
    }
    fun clock(ms:Long):String {
        val s=ms.coerceAtLeast(0)/1000
        return if(s>3599) "%d:%02d:%02d".format(Locale.ROOT,s/3600,s/60%60,s%60) else "%02d:%02d".format(Locale.ROOT,s/60,s%60)
    }
    fun roleAllowed(kind:Int,video:Boolean,audio:Boolean)=(kind==0 && video)||(kind==1 && audio)
    fun travels(fraction:Float,extent:Int,control:Int) = (fraction.coerceIn(0f,1f)*(extent-control).coerceAtLeast(0)).toInt()
    fun fraction(px:Float,extent:Int,control:Int)=(px/(extent-control).coerceAtLeast(1)).coerceIn(0f,1f)
}
