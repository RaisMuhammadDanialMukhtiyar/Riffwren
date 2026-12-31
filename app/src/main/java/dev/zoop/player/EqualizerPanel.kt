package dev.zoop.player

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.SeekBar
import android.widget.TextView

private val presets=linkedMapOf(
    "Flat" to List(10){0},
    "Bass" to listOf(10,10,6,2,0,0,0,0,0,0),
    "Vocal" to listOf(-6,-4,-2,0,3,5,6,4,0,-2),
    "Bright" to listOf(0,0,0,0,0,1,2,4,6,8),
    "Rock" to listOf(7,6,3,-1,-3,-2,2,5,6,5)
)
private fun db(steps:Int)=(if(steps>0)"+" else "")+if(steps%2==0)(steps/2).toString() else (steps*.5f).toString()

/** Plot the selected gain at each centre frequency, including preamp. */
private class EqGraph(val a:Ui):View(a){
    var settings=MusicEq()
    private val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE}
    private val path=Path()
    override fun onDraw(canvas:Canvas){
        val middle=height*.5f
        val inset=a.dp(14).toFloat()
        val span=(width-2*inset)/9f
        stroke.color=a.palette.muted
        stroke.strokeWidth=a.dp(1).toFloat()
        stroke.alpha=70
        canvas.drawLine(inset,middle,width-inset,middle,stroke)
        for(i in 0..9){
            val x=inset+i*span
            canvas.drawLine(x,middle*.25f,x,middle*1.75f,stroke)
        }
        stroke.color=if(settings.enabled)a.accent else a.palette.muted
        stroke.strokeWidth=a.dp(2).toFloat()
        stroke.style=Paint.Style.STROKE
        path.rewind()
        var last=0f
        settings.bands.forEachIndexed{i,value->
            val x=inset+i*span
            val y=middle-(value+settings.preamp).coerceIn(-26,26)*middle/32
            if(i==0)path.moveTo(x,y) else path.cubicTo(x-span/2,last,x-span/2,y,x,y)
            canvas.drawCircle(x,y,a.dp(2).toFloat(),stroke)
            last=y
        }
        canvas.drawPath(path,stroke)
    }
}

internal fun MainActivity.musicEqualizer(){
    val a=this
    var eq=MusicEq.read(prefs)
    sheet("Equalizer"){
        val graph=EqGraph(a).apply{background=round(palette.bg,18)}
        val status=label("",14,palette.muted,true).apply{oneLine();pad(12,0)}
        val toggle=preferenceToggle("On","music.eq",false){}
        val faders=mutableListOf<Pair<SeekBar,TextView>>()
        val presetButtons=mutableListOf<TextView>()
        fun refresh(){
            val name=presets.entries.find{it.value==eq.bands}?.key?:"Custom"
            status.text=if(eq.enabled)"$name  ·  10 bands" else "Bypassed"
            toggle.text=localize(if(eq.enabled)"On" else "Off")
            toggle.isChecked=eq.enabled
            graph.settings=eq;graph.invalidate()
            presetButtons.forEach{
                val active=it.tag==name
                if(it.isSelected!=active){
                    it.isSelected=active
                    it.background=round(if(active)accent else palette.bg,20)
                    it.setTextColor(if(active)palette.bg else palette.ink)
                }
            }
            faders.forEachIndexed{i,(bar,value)->
                val step=if(i==0)eq.preamp else eq.bands[i-1]
                bar.progress=step+24
                bar.stateDescription=db(step)+" dB"
                value.text=bar.stateDescription
            }
        }
        fun change(next:MusicEq){
            if(next==eq)return
            eq=next
            eq.save(prefs)
            session?.applyMusic(eq)
            refresh()
        }
        toggle.setOnCheckedChangeListener{_,on->change(eq.copy(enabled=on))}
        put(row().apply{put(status,0,WRAP,1f);put(toggle,WRAP,dp(46))})
        val choices=row()
        for((name,levels) in presets){
            val button=pill(name){
                // Leave headroom for boosts. Manual edits retain the user's preamp.
                change(MusicEq(true,-levels.max(),levels))
            }.apply{tag=name;minHeight=dp(36);textSize=13f;pad(13,6);background=round(palette.bg,20)}
            choices.put(button,WRAP,dp(38))
            (button.layoutParams as android.widget.LinearLayout.LayoutParams).marginEnd=dp(6)
            presetButtons.add(button)
        }
        put(HorizontalScrollView(a).apply{hideScrollBars();addView(choices);pad(4,5)})
        put(graph,MATCH,dp(78))
        val pre=label("",14,accent,true)
        put(row().apply{
            pad(12,5)
            put(label("Preamp",15,strong=true),0,WRAP,1f)
            put(pre,WRAP,dp(30))
        })
        val preamp=slider(24,48){change(eq.copy(enabled=true,preamp=it-24))}.apply{
            contentDescription="Preamp"
        }
        faders.add(preamp to pre)
        put(preamp)
        val faderRow=row().apply{layoutDirection=View.LAYOUT_DIRECTION_LTR}
        for((i,hz) in MusicEq.hz.withIndex()){
            val color=android.graphics.Color.HSVToColor(floatArrayOf(158f+i*18,if(light).85f else .55f,if(light).55f else 1f))
            val frequency=if(hz>=1000)"${hz/1000}k" else "$hz"
            val value=label("",10,color,true).apply{gravity=Gravity.CENTER;oneLine()}
            val bar=slider(24,48){progress->
                change(eq.copy(enabled=true,bands=eq.bands.toMutableList().apply{set(i,progress-24)}))
            }.apply{
                layoutDirection=View.LAYOUT_DIRECTION_LTR
                rotation=-90f
                contentDescription="$hz Hz"
                progressTintList=ColorStateList.valueOf(color);thumbTintList=progressTintList
                var x=0f;var y=0f;var scrolling=false
                val threshold=android.view.ViewConfiguration.get(a).scaledTouchSlop
                setOnTouchListener{v,e->
                    when(e.actionMasked){
                        MotionEvent.ACTION_DOWN->{
                            x=e.rawX;y=e.rawY;scrolling=false
                            v.parent.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_MOVE->{
                            val dx=kotlin.math.abs(e.rawX-x)
                            val dy=kotlin.math.abs(e.rawY-y)
                            if(dx>threshold&&dx>dy*1.3f){
                                scrolling=true
                                v.parent.requestDisallowInterceptTouchEvent(false)
                            }
                        }
                    }
                    scrolling&&e.actionMasked!=MotionEvent.ACTION_CANCEL
                }
            }
            faders.add(bar to value)
            val height=dp(158)
            val track=FrameLayout(a).apply{
                addView(bar,FrameLayout.LayoutParams(height,dp(44),Gravity.CENTER))
            }
            faderRow.put(column().apply{
                gravity=Gravity.CENTER
                background=round(palette.bg,20)
                put(value,MATCH,dp(30))
                put(track,MATCH,height)
                put(a.label(frequency,12,palette.ink,true).apply{gravity=Gravity.CENTER},MATCH,dp(32))
            },dp(48),WRAP)
            (faderRow.getChildAt(i).layoutParams as android.widget.LinearLayout.LayoutParams).marginEnd=dp(5)
        }
        put(HorizontalScrollView(a).apply{hideScrollBars();addView(faderRow);pad(3,7)})
        put(a.label("Swipe across the bands for higher frequencies. Adjusting a slider turns the EQ on.",13,palette.muted).apply{pad(10,7)})
        refresh()
    }
}
