package dev.zoop.player

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.PopupWindow

/** A non-focusable panel keeps hardware key repeats going to the activity or open sheet. */
internal class MusicVolume(private val a:MainActivity,private val player:Watch){
    private val text=a.label("",13,Color.WHITE,true).apply{gravity=Gravity.CENTER;oneLine()}
    private val mute=a.glyph(R.drawable.ic_volume2,"Mute",Color.WHITE){
        player.command(Key.MUTE)
        show()
    }
    private val slider=a.slider(0,100){player.setMusicVolume(it);update();schedule()}.apply{
        contentDescription="Music volume"
        rotation=-90f
        layoutDirection=View.LAYOUT_DIRECTION_LTR
        progressBackgroundTintList=ColorStateList.valueOf(0x50FFFFFF)
        setOnTouchListener{_,e->
            if(e.actionMasked==MotionEvent.ACTION_DOWN)panelHold=true
            if(e.actionMasked==MotionEvent.ACTION_CANCEL||e.actionMasked==MotionEvent.ACTION_UP){
                panelHold=false;schedule()
            }
            false
        }
    }
    private val body=a.column().apply{
        gravity=Gravity.CENTER
        pad(5,7);background=a.round(0xF5090A0E.toInt(),34)
        put(mute,a.dp(46),a.dp(46))
        put(text,MATCH,a.dp(24))
        val length=(a.windowManager.currentWindowMetrics.bounds.height()-a.dp(204)).coerceIn(a.dp(70),a.dp(184))
        put(FrameLayout(a).apply{
            addView(slider,FrameLayout.LayoutParams(length,a.dp(48),Gravity.CENTER))
        },MATCH,length)
        put(a.glyph(R.drawable.library_more,"Volume and boost",Color.WHITE){
            dismiss();player.command(Key.LEVEL)
        },a.dp(46),a.dp(46))
    }
    private val popup=PopupWindow(body,a.dp(62),WRAP,false).apply{
        isOutsideTouchable=false
        animationStyle=0
        elevation=a.dp(10).toFloat()
    }
    private var panelHold=false
    private val hide=Runnable{
        if(panelHold)return@Runnable
        if(!a.moves)dismiss() else body.animate().alpha(0f).translationX(a.dp(10).toFloat())
            .setDuration(145).withEndAction{dismiss()}.start()
    }
    private fun schedule(){
        body.removeCallbacks(hide)
        body.postDelayed(hide,2600)
    }
    fun update(){
        val color=ColorStateList.valueOf(player.musicColor)
        slider.thumbTintList=color;slider.progressTintList=color
        slider.progress=player.level.coerceAtMost(100)
        text.text=if(player.muted)"Muted" else "${player.level}%"
        mute.alpha=if(player.muted).5f else 1f
        mute.contentDescription=if(player.muted)"Unmute" else "Mute"
    }
    fun show(){
        if(a.isFinishing||a.isDestroyed)return
        update()
        body.animate().cancel()
        if(!popup.isShowing){
            val parent=a.dialog?.window?.decorView?:a.root
            if(!parent.isAttachedToWindow)return
            popup.showAtLocation(parent,Gravity.CENTER_VERTICAL or Gravity.RIGHT,a.insets.right+a.dp(12),0)
            if(a.moves){body.alpha=0f;body.translationX=a.dp(16).toFloat()}
        }
        if(a.moves)body.animate().alpha(1f).translationX(0f).setDuration(155)
            .setInterpolator(DecelerateInterpolator()).start()
        else{body.alpha=1f;body.translationX=0f}
        schedule()
    }
    fun dismiss(){
        panelHold=false;body.removeCallbacks(hide);body.animate().cancel();popup.dismiss()
    }
}
