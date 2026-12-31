package dev.zoop.player

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View

internal enum class FolderStyle(val title:String){STACKED("Stacked"),CLASSIC("Classic")}

// Saved by ordinal. The first two options adapt to the current library theme.
internal enum class FolderColor(val title:String,val fill:Int=0){
    VARIETY("Multicolor"),THEME("One theme color"),
    WHITE("Pure White",Color.WHITE),BLACK("Pure Black",Color.BLACK),
    IVORY("Pure Ivory",0xFFFFFAF0.toInt()),MIST("Pure Mist",0xFFE5EDFB.toInt()),
    MINT("Pure Mint",0xFFC1EAD7.toInt()),MIDNIGHT("Pure Midnight",0xFF131F38.toInt()),
    PLUM("Pure Plum",0xFF492D58.toInt()),PINE("Pure Pine",0xFF174438.toInt()),
    SKY("Sky",0xFF79C5F3.toInt()),LILAC("Lilac",0xFFC9B1EF.toInt()),
    ROSE("Rose",0xFFEE99AA.toInt()),PEACH("Peach",0xFFFFBD97.toInt())
}
internal val Ui.folderColor get()=FolderColor.entries.getOrNull(prefs.getInt("folderColor",0))?:FolderColor.VARIETY

/** Both silhouettes use the same play target and file count in the grid and list. */
internal class FolderArtwork(a:MainActivity,private val style:LibraryStyle,private val shape:FolderStyle):View(a){
    companion object {
        private val tab=Path().apply{
            moveTo(0f,120f)
            lineTo(0f,26f)
            quadTo(0f,5f,21f,5f)
            lineTo(60f,5f)
            cubicTo(78f,5f,78f,23f,96f,23f)
            lineTo(162f,23f)
            quadTo(183f,23f,183f,44f)
            lineTo(183f,120f)
            close()
        }
        private val play=Path().apply{
            moveTo(20f,38f)
            quadTo(20f,33f,24f,36f)
            lineTo(44f,49f)
            quadTo(47f,51f,44f,53f)
            lineTo(24f,66f)
            quadTo(20f,69f,20f,64f)
            close()
        }
    }
    private val fill=Paint(Paint.ANTI_ALIAS_FLAG)
    private val number=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply{
        textAlign=Paint.Align.CENTER
        typeface=Typeface.create(Typeface.DEFAULT,700,true)
        textSize=21f
        color=this@FolderArtwork.style.badgeInk
    }
    private var stack=style.folders[0]
    private val uniform=style.folders.size==1
    private val contrast=if(uniform&&Color.luminance(stack.front)>.24f)shade("101720") else Color.WHITE
    private val countColor=if(uniform)blend(stack.front,contrast,.84f) else style.badge
    private val outline=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        this.style=Paint.Style.STROKE;strokeWidth=2f
        color=if(contrast==Color.WHITE)0x40FFFFFF else 0x34101720
    }
    private var total=""
    fun bind(index:Int,size:Int,audio:Boolean,added:Int){
        stack=style.folders[index%style.folders.size]
        total=size.toString()
        contentDescription=if(audio)if(size==1)"1 track" else "$size tracks"
            else if(size==1)"1 video" else "$size videos"
        stateDescription=when{
            added==0->null
            audio->if(added==1)"1 new track" else "$added new tracks"
            else->if(added==1)"1 new video" else "$added new videos"
        }
        invalidate()
    }
    override fun onDraw(c:Canvas){
        val save=c.save()
        c.scale(width/183f,height/157f)
        when(shape){
            FolderStyle.STACKED->{
                fill.color=stack.last
                c.drawRoundRect(14f,0f,169f,87f,25f,25f,fill)
                fill.color=stack.second
                c.drawRoundRect(7f,11.5f,176f,108f,27f,27f,fill)
                fill.color=stack.front
                c.drawRoundRect(0f,23f,183f,157f,31f,31f,fill)
                if(uniform)c.drawRoundRect(1f,24f,182f,156f,30f,30f,outline)
            }
            FolderStyle.CLASSIC->{
                fill.color=stack.second
                c.drawPath(tab,fill)
                fill.color=stack.last
                c.drawRoundRect(11f,30f,172f,94f,12f,12f,fill)
                fill.color=stack.front
                c.drawRoundRect(0f,38f,183f,157f,20f,20f,fill)
                if(uniform)c.drawRoundRect(1f,39f,182f,156f,19f,19f,outline)
                c.translate(0f,15f)
            }
        }
        fill.color=contrast
        c.drawPath(play,fill)
        // The circle extends inwards only when a large library needs more room.
        val extra=(number.measureText(total)-28f).coerceAtLeast(0f)
        fill.color=countColor
        if(uniform)number.color=if(contrast==Color.WHITE)shade("101720") else Color.WHITE
        c.drawRoundRect(127f-extra,35f,171f,79f,22f,22f,fill)
        c.drawText(total,149f-extra/2,57f-(number.ascent()+number.descent())/2,number)
        c.restoreToCount(save)
    }
}
