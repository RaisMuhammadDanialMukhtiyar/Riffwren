package dev.zoop.player

import android.content.Context
import android.graphics.*
import android.view.View
import android.animation.ValueAnimator
import kotlin.math.*
import android.widget.ImageView

internal val Ui.musicAccent:Int get()=if(themeIndex==6||themeIndex==8||themeIndex==9)0xFFFF612F.toInt() else accent
internal val Ui.musicInk:Int get()=if(light)0xFF141416.toInt() else palette.ink
internal val Ui.musicMuted:Int get()=if(light)0xFF737174.toInt() else palette.muted

/** Share a downsampled copy of the album image with the surface under the controls. */
internal class CoverBackdrop(context:Context):ImageView(context){
    override fun setImageBitmap(bm:Bitmap?){
        super.setImageBitmap(bm?.let{Bitmap.createScaledBitmap(it,12,12,true)})
    }
}

// Preserve the existing layout when a video is playing in listen-only mode.
internal class ListenLayout(context:Context,w:Int,h:Int){
    val wide=w>h
    private val panel=if(wide)minOf(w/2,h) else 0
    private val unit=minOf(context.dp(48),(w-panel)/6,h/7).coerceAtLeast(1)
    val seam=if(wide)0 else minOf((h*.51f).toInt(),w+unit)
    val barHeight=unit+minOf(context.dp(12),h/35)
    val radius=if(wide)0 else minOf((w*.19f).toInt(),(h-seam)/5)
    val art=if(wide)Rect(0,0,panel,h) else Rect(0,0,w,seam+radius)
}

internal class MusicLayout(context:Context,w:Int,h:Int){
    val wide=w>h
    val panel=if(wide)minOf(w/2,h) else 0
    val unit=minOf(context.dp(48),(w-panel)/6,h/8).coerceAtLeast(1)
    val head=unit+unit/8
    private val area=if(wide)panel else w
    private val gutter=minOf(context.dp(15),area/20)
    private val size=minOf(area-2*gutter,if(wide)h-head-gutter else (h*.465f).toInt()).coerceAtLeast(1)
    private val y=if(wide)head+(h-head-size)/2 else head
    val art=Rect((area-size)/2,y,(area-size)/2+size,y+size)
    private val seam=if(wide)0 else art.bottom
    val room=h-seam
    fun line(f:Float)=seam+(room*f).roundToInt()
}

/** Fit the original aspect ratio first, then round the visible image, including non-square art. */
internal class MusicCover @JvmOverloads constructor(a:Ui,private val compact:Boolean=false):ImageView(a){
    var onReady:((Bitmap)->Unit)?=null
    private val clip=Path()
    private val rect=RectF()
    private val corner=a.dp(14).toFloat()
    init{scaleType=if(compact)ScaleType.CENTER_CROP else ScaleType.FIT_CENTER}
    override fun setImageBitmap(bm:Bitmap?){
        super.setImageBitmap(bm)
        if(bm!=null)onReady?.invoke(bm)
    }
    override fun onDraw(canvas:Canvas){
        val image=drawable?:return
        rect.set(image.bounds)
        imageMatrix.mapRect(rect)
        val radius=minOf(corner,min(rect.width(),rect.height())*.06f)
        clip.rewind()
        if(compact)clip.addOval(0f,0f,width.toFloat(),height.toFloat(),Path.Direction.CW)
        else clip.addRoundRect(rect,radius,radius,Path.Direction.CW)
        val saved=canvas.save()
        canvas.clipPath(clip)
        super.onDraw(canvas)
        canvas.restoreToCount(saved)
    }
}

internal data class AlbumColors(val top:Int,val middle:Int,val bottom:Int,val highlight:Int){
    companion object {
        fun fallback(accent:Int)=AlbumColors(0xff202333.toInt(),0xff363e56.toInt(),0xff101420.toInt(),accent)
        fun from(b:Bitmap):AlbumColors{
            // A small hue histogram avoids the muddy average of complementary colors.
            val sample=Bitmap.createScaledBitmap(b,20,20,true)
            val pixels=IntArray(400)
            sample.getPixels(pixels,0,20,0,0,20,20)
            val hues=FloatArray(24)
            val lows=FloatArray(24)
            val hsv=FloatArray(3)
            var saturation=0f
            for((i,c) in pixels.withIndex()){
                if(Color.alpha(c)<96)continue
                Color.colorToHSV(c,hsv)
                val bucket=((hsv[0]+7.5f)/15).toInt()%24
                val weight=hsv[1]*hsv[1]*(.3f+hsv[2])
                hues[bucket]+=weight
                if(i>=200)lows[bucket]+=weight
                saturation+=hsv[1]
            }
            val main=hues.indices.maxBy{hues[it]}
            // Favor a distinct supporting hue from the lower half when one is present.
            val threshold=max(1f,lows.max()*.08f)
            val second=lows.indices.filter{abs(it-main) in 3..21&&lows[it]>threshold}
                .maxByOrNull{lows[it]}?:main
            val sat=if(saturation<12f).04f else (.31f+saturation/650).coerceAtMost(.77f)
            fun shade(i:Int,s:Float,v:Float)=Color.HSVToColor(floatArrayOf(i*15f,s,v))
            return AlbumColors(shade(main,sat,.27f),shade(main,sat,.52f),
                shade(second,sat+.09f,.19f),shade(main,sat*.55f,1f))
        }
    }
}

/** Animate one four-color palette without moving or rebuilding any controls. */
internal class AlbumBackdrop(private val a:Ui,private val changed:(Int)->Unit):View(a){
    private val gradient=android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(Color.BLACK,Color.BLACK))
    private var current=AlbumColors.fallback(a.musicAccent)
    private var anim:ValueAnimator?=null
    init{background=gradient;applyColors(current)}
    private fun applyColors(c:AlbumColors){
        current=c
        gradient.colors=intArrayOf(c.top,c.middle,c.bottom)
        changed(c.highlight)
    }
    fun blend(to:AlbumColors){
        anim?.cancel()
        val from=current
        if(!a.moves||!isShown||from==to){applyColors(to);return}
        anim=ValueAnimator.ofFloat(0f,1f).apply{
            duration=380
            addUpdateListener{v->
                val t=v.animatedFraction
                fun mix(x:Int,y:Int):Int{
                    fun channel(a:Int,b:Int)=(a+(b-a)*t).roundToInt()
                    return Color.rgb(channel(Color.red(x),Color.red(y)),channel(Color.green(x),Color.green(y)),channel(Color.blue(x),Color.blue(y)))
                }
                applyColors(AlbumColors(mix(from.top,to.top),mix(from.middle,to.middle),
                    mix(from.bottom,to.bottom),mix(from.highlight,to.highlight)))
            }
            start()
        }
    }
    override fun onDetachedFromWindow(){anim?.cancel();super.onDetachedFromWindow()}
}

/** Animate only the played range. Both ends of the wave meet the fixed seek axis. */
internal class MusicRail(private val a:Ui){
    var tint=Color.WHITE
    private val unit=a.resources.displayMetrics.density
    private val wave=Path()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND;strokeWidth=unit*6f
    }
    private var movingSince=-1L
    fun draw(c:Canvas,v:View,progress:Float,active:Boolean,playing:Boolean){
        val y=v.height*.5f
        val start=v.paddingLeft.toFloat()
        val end=(v.width-v.paddingRight).toFloat().coerceAtLeast(start)
        val head=start+(end-start)*progress.coerceIn(0f,1f)
        paint.style=Paint.Style.STROKE
        paint.color=0x52FFFFFF
        c.drawLine(head,y,end,y,paint)
        paint.color=tint
        if(playing&&!active&&a.moves&&v.isShown&&head-start>unit*8f){
            val now=android.os.SystemClock.uptimeMillis()
            if(movingSince<0)movingSince=now
            val amplitude=min(3.8f*unit,(y-3*unit).coerceAtLeast(0f))*min(1f,(now-movingSince)/190f)
            val phase=(now%1500L)*(2*PI/1500)
            val wavelength=36f*unit
            wave.rewind()
            wave.moveTo(start,y)
            var x=start
            while(x<head){
                x=min(x+2*unit,head)
                val taper=min(1f,min(x-start,head-x)/(12f*unit))
                val offset=sin((x-start)*2*PI/wavelength-phase).toFloat()
                wave.lineTo(x,y+amplitude*offset*taper)
            }
            c.drawPath(wave,paint)
            v.postInvalidateOnAnimation()
        }else{
            movingSince=-1L
            c.drawLine(start,y,head,y,paint)
        }
        paint.style=Paint.Style.FILL
        c.drawCircle(head,y,unit*if(active)8f else 7f,paint)
    }
}
