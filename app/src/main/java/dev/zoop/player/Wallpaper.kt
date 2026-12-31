package dev.zoop.player

import android.app.Dialog
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

/** Store fractions of the cropped edges, so scaling and rotation never expose blank borders. */
internal class Wallpaper(private val a:MainActivity,bitmap:Bitmap?,fresh:Boolean=false):ImageView(a){
    private var zoom=if(fresh)1f else a.prefs.getInt("wallZoom",100).coerceIn(100,400)/100f
    private var xCrop=if(fresh).5f else a.prefs.getInt("wallX",5000).coerceIn(0,10000)/10000f
    private var yCrop=if(fresh).5f else a.prefs.getInt("wallY",5000).coerceIn(0,10000)/10000f
    private var blur=a.prefs.getInt("wallBlur",if(a.glass)8 else 0).coerceIn(0,25)
    init{
        scaleType=ScaleType.MATRIX
        setImageBitmap(bitmap)
        alpha=a.prefs.getInt("opacity",32)/100f
        blur(blur)
    }
    fun blur(value:Int){
        blur=value
        val px=a.dp(value).toFloat()
        setRenderEffect(if(px>0&&drawable!=null)RenderEffect.createBlurEffect(px,px,Shader.TileMode.CLAMP) else null)
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        frame()
    }
    private fun frame(){
        val d=drawable?:return
        val scale=maxOf(width.toFloat()/d.intrinsicWidth,height.toFloat()/d.intrinsicHeight)*zoom
        imageMatrix=Matrix().apply{
            setScale(scale,scale)
            postTranslate((width-d.intrinsicWidth*scale)*xCrop,(height-d.intrinsicHeight*scale)*yCrop)
        }
    }
    private fun adjust(factor:Float,x:Float,y:Float,dx:Float=0f,dy:Float=0f){
        val d=drawable?:return
        val base=maxOf(width.toFloat()/d.intrinsicWidth,height.toFloat()/d.intrinsicHeight)
        val next=(zoom*factor).coerceIn(1f,4f)
        fun crop(size:Int,pixels:Int,origin:Float,focus:Float,delta:Float):Float{
            val extra=pixels*base*next-size
            if(extra<1f)return .5f
            val offset=origin*(pixels*base*zoom-size)
            return (((focus+offset)*next/zoom-focus-delta)/extra).coerceIn(0f,1f)
        }
        xCrop=crop(width,d.intrinsicWidth,xCrop,x,dx)
        yCrop=crop(height,d.intrinsicHeight,yCrop,y,dy)
        zoom=next;frame()
    }
    fun enableGestures(){
        val scale=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
            override fun onScale(detector:ScaleGestureDetector):Boolean{
                adjust(detector.scaleFactor,detector.focusX,detector.focusY)
                return true
            }
        })
        var lastX=0f;var lastY=0f
        setOnTouchListener{_,e->
            scale.onTouchEvent(e)
            if(e.actionMasked==MotionEvent.ACTION_MOVE&&e.pointerCount==1&&!scale.isInProgress)
                adjust(1f,e.x,e.y,e.x-lastX,e.y-lastY)
            val index=if(e.actionMasked==MotionEvent.ACTION_POINTER_UP&&e.actionIndex==0)1 else 0
            lastX=e.getX(index);lastY=e.getY(index)
            true
        }
    }
    fun reset(){xCrop=.5f;yCrop=.5f;zoom=1f;frame()}
    fun save(){
        a.prefs.edit().putInt("wallX",(xCrop*10000).roundToInt()).putInt("wallY",(yCrop*10000).roundToInt())
            .putInt("wallZoom",(zoom*100).roundToInt()).putInt("wallBlur",blur)
            .putInt("opacity",(alpha*100).roundToInt()).apply()
    }
}

internal fun MainActivity.frameWallpaper(bitmap:Bitmap,fresh:Boolean,commit:(Wallpaper)->Unit){
    dialog?.dismiss()
    val editor=Dialog(this,android.R.style.Theme_Material_NoActionBar)
    dialog=editor
    val container=FrameLayout(this).apply{background=backdrop()}
    val preview=Wallpaper(this,bitmap,fresh).apply{enableGestures();contentDescription="Background preview"}
    container.addView(preview,MATCH,MATCH)
    val toolbar=row().apply{
        background=surface(24,palette.panel);pad(3)
        put(glyph(R.drawable.ic_x,"Cancel"){editor.dismiss()},dp(48),dp(48))
        put(label("Adjust image",17,strong=true).apply{oneLine();gravity=Gravity.CENTER},0,WRAP,1f)
        put(glyph(R.drawable.ic_check,"Save background",accent){editor.dismiss();commit(preview)},dp(48),dp(48))
    }
    val controls=column().apply{
        pad(14,6);background=surface(24,palette.panel)
        put(row().apply{
            put(label("Drag to move · Pinch to zoom",13,palette.muted),0,WRAP,1f)
            put(pill("Reset"){preview.reset()},WRAP)
        })
        fun setting(title:String,value:Int,max:Int,action:(Int)->Unit){
            put(row().apply{
                put(label(title,14),dp(76))
                put(slider(value,max,action).apply{contentDescription=title},0,WRAP,1f)
            })
        }
        setting("Opacity",(preview.alpha*100).roundToInt(),100){preview.alpha=it/100f}
        setting("Blur",prefs.getInt("wallBlur",if(glass)8 else 0),25){preview.blur(it)}
    }
    fun layout(gravity:Int)=FrameLayout.LayoutParams(minOf(root.width-dp(24),dp(420)),WRAP,gravity or Gravity.CENTER_HORIZONTAL)
        .apply{setMargins(0,dp(10),0,dp(10))}
    container.addView(toolbar,layout(Gravity.TOP))
    container.addView(controls,layout(Gravity.BOTTOM))
    editor.setContentView(container)
    editor.setOnDismissListener{if(dialog===editor)dialog=null}
    editor.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    editor.show()
    editor.window?.setLayout(MATCH,MATCH)
}
