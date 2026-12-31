package dev.zoop.player

import android.graphics.*
import android.view.View

/** A passive gauge so vertical swipes keep their normal range and boost threshold. */
internal class LevelRail(private val a:Ui,volume:Boolean):View(a){
    private val icon=a.getDrawable(if(volume)R.drawable.ic_volume2 else R.drawable.ic_sun)!!.mutate().apply{setTint(Color.WHITE)}
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var value=0
    private val half=a.dp(3).toFloat()
    init{visibility=INVISIBLE;importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    fun display(level:Int){
        if(value!=level){value=level;invalidate()}
        if(visibility!=VISIBLE||alpha!=1f){animate().cancel();visibility=VISIBLE;alpha=1f}
    }
    fun hide(fade:Boolean=false){
        animate().cancel()
        if(fade&&a.moves&&visibility==VISIBLE)animate().alpha(0f).setDuration(155).withEndAction{visibility=INVISIBLE}.start()
        else visibility=INVISIBLE
    }
    override fun onDraw(canvas:Canvas){
        val x=width/2f
        val side=minOf(a.dp(22),height/5)
        val left=(width-side)/2
        icon.setBounds(left,0,left+side,side)
        icon.draw(canvas)
        val y=side+a.dp(8).toFloat()
        val end=height-1f
        paint.color=0x88000000.toInt()
        canvas.drawRoundRect(x-half-1,y-1,x+half+1,end+1,half+1,half+1,paint)
        paint.color=0x64FFFFFF
        canvas.drawRoundRect(x-half,y,x+half,end,half,half,paint)
        val save=canvas.save()
        canvas.clipRect(0f,end-(end-y)*value.coerceIn(0,100)/100f,width.toFloat(),end)
        paint.color=Color.WHITE
        canvas.drawRoundRect(x-half,y,x+half,end,half,half,paint)
        if(value>100){
            canvas.clipRect(0f,end-(end-y)*(value-100)/98f,width.toFloat(),end)
            paint.color=0xFFFF743D.toInt()
            canvas.drawRoundRect(x-half,y,x+half,end,half,half,paint)
        }
        canvas.restoreToCount(save)
    }
}
