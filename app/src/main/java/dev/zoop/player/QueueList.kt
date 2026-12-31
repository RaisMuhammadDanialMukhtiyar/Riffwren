package dev.zoop.player

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ListView
import kotlin.math.abs

/** Keep the drag on the list so recycling a row during edge scrolling is safe. */
internal class QueueList(private val a:Ui,private val move:(Int,Int)->Unit):ListView(a){
    private val slop=ViewConfiguration.get(a).scaledTouchSlop
    private val marker=Paint().apply{color=a.playerAccent;strokeWidth=a.dp(3).toFloat()}
    private var source=INVALID_POSITION
    private var target=INVALID_POSITION
    private var startY=0f
    private var fingerY=0f
    private var handle:View?=null
    private val scroll=object:Runnable{
        override fun run(){
            if(target==INVALID_POSITION)return
            val dy=when{
                fingerY<a.dp(30)->-a.dp(5)
                fingerY>height-a.dp(30)->a.dp(5)
                else->return
            }
            if(!canScrollList(dy))return
            scrollListBy(dy)
            locate()
            postOnAnimation(this)
        }
    }
    private fun locate(){
        if(childCount==0)return
        val y=fingerY.toInt().coerceIn(0,height-1)
        target=pointToPosition(width/2,y).takeIf{it!=INVALID_POSITION}?:lastVisiblePosition
        invalidate()
    }
    private fun finish(){
        removeCallbacks(scroll)
        handle?.isPressed=false
        handle=null
        source=INVALID_POSITION
        target=INVALID_POSITION
        invalidate()
    }
    override fun onDetachedFromWindow(){finish();super.onDetachedFromWindow()}
    override fun dispatchTouchEvent(event:MotionEvent):Boolean{
        if(event.actionMasked==MotionEvent.ACTION_DOWN){
            finish()
            val at=pointToPosition(event.x.toInt(),event.y.toInt())
            val row=getChildAt(at-firstVisiblePosition)
            val grip=row?.findViewWithTag<View>(GRIP)
            if(grip!=null&&event.x-row.left>=grip.left&&event.x-row.left<grip.right){
                handle=grip
                grip.isPressed=true
                startY=event.y
                source=at
                return true
            }
        }
        val grip=handle?:return super.dispatchTouchEvent(event)
        when(event.actionMasked){
            MotionEvent.ACTION_MOVE->{
                fingerY=event.y
                if(target!=INVALID_POSITION||abs(fingerY-startY)>slop){
                    locate()
                    removeCallbacks(scroll)
                    postOnAnimation(scroll)
                }
            }
            MotionEvent.ACTION_UP->{
                val from=source
                val to=target
                finish()
                if(to==INVALID_POSITION)grip.performClick()
                else if(from!=to&&event.x in 0f..width.toFloat())move(from,to)
            }
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_POINTER_DOWN->finish()
        }
        return true
    }
    override fun dispatchDraw(canvas:Canvas){
        super.dispatchDraw(canvas)
        if(target==INVALID_POSITION||target==source)return
        val row=getChildAt(target-firstVisiblePosition)?:return
        val y=(if(target>source)row.bottom else row.top).toFloat()
        canvas.drawLine(paddingLeft.toFloat(),y,width-paddingRight.toFloat(),y,marker)
    }
    companion object{const val GRIP="queue-grip"}
}
