package dev.zoop.player

import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.view.*
import android.widget.*
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val POSITION_X="subtitleCenterX"
private const val POSITION_Y="subtitleCenterY"
private const val SCALE=10000

internal fun Ui.resetCaptionPosition(bottom:Int=12){
    prefs.edit().remove(POSITION_X).remove(POSITION_Y).putInt("captionBottom",bottom).apply()
}

/** Own the pointer only when it lands on a visible cue. The video below keeps all other gestures. */
internal class CaptionOverlay(
    private val a:MainActivity,
    private val enabledForDrag:()->Boolean,
    private val nativeTrack:()->Boolean,
    private val onPress:()->Unit,
    private val onDrag:()->Unit,
    private val onTap:()->Unit
):FrameLayout(a){
    val text=CaptionLabel(a).apply{gravity=Gravity.CENTER;visibility=GONE}
    private val picture=a.column().apply{gravity=Gravity.CENTER;visibility=GONE}
    private var bitmaps=emptyList<Bitmap>()
    private var tinted:Int?=null
    private var overlayOnly=false
    private val activeLayer get()=nativeView?.takeUnless{overlayOnly}
    private val sizeFactor get()=(text.textSize/android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP,18f,resources.displayMetrics)).coerceIn(.5f,2f)
    private val cue=a.column().apply{
        gravity=Gravity.CENTER
        put(picture,WRAP,WRAP)
        put(text,WRAP,WRAP)
    }
    private var nativeView:TextureView?=null
    private val bounds=RectF()
    private val safe=RectF()
    private val slop=ViewConfiguration.get(a).scaledTouchSlop
    private var pip=false
    private var pointer=-1
    private var dragging=false
    private var placing=false
    private var pinchSpan=0f
    private var originalSize=18
    private var originalPixels=0f
    private var resized=18
    private var downY=0f
    private var originalY=0f
    private var custom=false
    private var centerY=.88f
    private var bottom=12
    private var pending:Cue?=null
    private data class Cue(val lines:CharSequence,val images:List<Bitmap>)

    init{
        // SurfaceView punches a hole in the window. Keep this full-size overlay
        // in Android's drawing region even between cues and while controls fade.
        // Otherwise the last cue can be the only rectangle left for the next tap.
        setWillNotDraw(false)
        addView(cue,LayoutParams(WRAP,WRAP,Gravity.TOP or Gravity.LEFT))
        refresh(false)
    }

    fun refresh(small:Boolean){
        pip=small
        centerY=a.prefs.getInt(POSITION_Y,SCALE*88/100).coerceIn(0,SCALE)/SCALE.toFloat()
        custom=a.prefs.contains(POSITION_Y)
        bottom=a.prefs.getInt("captionBottom",12).coerceIn(1,75)
        val color=text.currentTextColor
        if(color!=tinted){
            tinted=color
            nativeView?.setRenderEffect(if(color==Color.WHITE)null else
                RenderEffect.createColorFilterEffect(LightingColorFilter(color,0)))
        }
        styleImages()
        requestLayout()
    }

    private fun styleImages(){
        if(bitmaps.isEmpty())return
        val filter=if(text.currentTextColor==Color.WHITE)null else LightingColorFilter(text.currentTextColor,0)
        picture.setBackgroundColor((text.background as? ColorDrawable)?.color?:Color.TRANSPARENT)
        for(i in bitmaps.indices)(picture.getChildAt(i) as ImageView).colorFilter=filter
    }

    fun useLocalCaptions(enabled:Boolean){
        if(enabled==overlayOnly)return
        clear()
        overlayOnly=enabled
        nativeView?.alpha=if(enabled)0f else 1f
    }

    fun show(lines:CharSequence,images:List<Bitmap>){
        // A line can expire while the finger is moving. Apply only the latest cue at release.
        if(pointer>=0){pending=Cue(lines,images);return}
        text.text=lines
        text.visibility=if(lines.isEmpty())GONE else VISIBLE
        if(images==bitmaps)return
        bitmaps=images
        while(picture.childCount>images.size)picture.removeViewAt(picture.childCount-1)
        images.forEachIndexed{i,image->
            if(i>=picture.childCount)picture.put(ImageView(a).apply{scaleType=ImageView.ScaleType.FIT_CENTER},WRAP,WRAP)
            (picture.getChildAt(i) as ImageView).setImageBitmap(image)
        }
        picture.visibility=if(images.isEmpty())GONE else VISIBLE
        styleImages()
        requestLayout()
    }

    fun clear(){
        if(pointer>=0)finish(false)
        placing=false;pending=null
        parent?.requestDisallowInterceptTouchEvent(false)
        show("",emptyList())
    }

    // One gesture anywhere on the picture. This works between lines and on devices
    // where the alpha mask of a native subtitle surface cannot be read.
    fun positionOnNextTouch(){placing=true}

    fun attachNative():TextureView{
        detachNative()
        val layer=TextureView(a).apply{isOpaque=false}
        nativeView=layer
        tinted=null
        refresh(pip)
        bounds.setEmpty()
        addView(layer,0,LayoutParams(MATCH,MATCH,Gravity.CENTER))
        return layer
    }

    fun detachNative(){
        nativeView?.let{removeView(it)}
        nativeView=null;nativeBox.setEmpty();overlayOnly=false
        bounds.setEmpty()
    }

    override fun onMeasure(w:Int,h:Int){
        val width=MeasureSpec.getSize(w)
        val height=MeasureSpec.getSize(h)
        val pad=a.dp(if(pip)1 else 4)
        val i=a.insets
        val left=if(pip)pad else i.left+pad
        val top=if(pip)pad else i.top+pad
        val right=if(pip)pad else i.right+pad
        // Keep glyph descenders and shadows above gesture navigation, even with hidden bars.
        val bottom=if(pip)pad else maxOf(i.bottom+pad,a.dp(14),(height*.045f).roundToInt())
        safe.set(left.toFloat(),top.toFloat(),maxOf(left+1,width-right).toFloat(),maxOf(top+1,height-bottom).toFloat())
        val maxWidth=minOf(safe.width().toInt(),(width*.94f).toInt()).coerceAtLeast(1)
        val maxHeight=safe.height().toInt().coerceAtLeast(1)
        if(text.maxWidth!=maxWidth)text.maxWidth=maxWidth
        if(bitmaps.isNotEmpty()){
            // Scale a group of simultaneous PGS/DVB cues as a unit, preserving aspect ratios.
            val wide=bitmaps.maxOf{it.width}.toFloat()
            val tall=bitmaps.sumOf{it.height.toLong()}.toFloat()
            val space=if(text.visibility==VISIBLE)maxHeight*.55f else maxHeight.toFloat()
            val scale=minOf(maxWidth/wide,space/tall,text.textSize*1.85f/bitmaps.minOf{it.height})
            bitmaps.forEachIndexed{i,image->
                val child=picture.getChildAt(i)
                val params=child.layoutParams
                val newWidth=(image.width*scale).roundToInt().coerceAtLeast(1)
                val newHeight=(image.height*scale).roundToInt().coerceAtLeast(1)
                if(params.width!=newWidth||params.height!=newHeight){
                    params.width=newWidth;params.height=newHeight
                    // Text is GONE for image-only cues. Invalidate the wrapping parents' measure caches too.
                    child.forceLayout()
                    picture.forceLayout()
                    cue.forceLayout()
                }
            }
        }
        super.onMeasure(w,h)
        // Measure the complete wrapped block. Setting TextView.maxHeight discards the final
        // line on small landscape screens, particularly with large system fonts.
        cue.measure(MeasureSpec.makeMeasureSpec(maxWidth,MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED))
        val fit=minOf(1f,maxHeight.toFloat()/cue.measuredHeight.coerceAtLeast(1))
        cue.pivotX=0f;cue.pivotY=0f;cue.scaleX=fit;cue.scaleY=fit
    }

    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        super.onLayout(changed,l,t,r,b)
        if(pointer<0||pinchSpan>0f||placing)place()
    }

    private var controlsTop=Int.MAX_VALUE
    fun avoidControls(top:Int){
        if(controlsTop==top)return
        controlsTop=top
        if(pointer<0&&height>0)place()
    }
    private fun place(){
        val baseline=if(pip)minOf(safe.bottom,height-a.dp(3).toFloat())
            else minOf(safe.bottom,(height-height*bottom/100).toFloat(),controlsTop.toFloat())
        fun top(h:Float):Float{
            val desired=if(custom&&!pip)safe.top+centerY*safe.height()-h*.5f else baseline-h
            return desired.coerceIn(safe.top,maxOf(safe.top,safe.bottom-h))
        }
        val native=activeLayer
        if(native!=null){
            // Never assume VLC has applied a margin. Anchor even the last pixel of its
            // transparent texture above the bottom inset until actual bounds are available.
            val box=nativePixels(native)
            val factor=minOf(if(pip)1f else sizeFactor,safe.height()/box.height().coerceAtLeast(1f),
                safe.width()/box.width().coerceAtLeast(1f))
            native.pivotX=box.centerX()
            native.pivotY=box.top
            native.scaleX=factor;native.scaleY=factor
            native.translationX=safe.centerX()-box.centerX()
            native.translationY=top(box.height()*factor)-box.top
            return
        }
        cue.translationX=safe.centerX()-cue.width*cue.scaleX*.5f
        cue.translationY=top(cue.height*cue.scaleY)
    }

    private val nativeBox=RectF()
    private fun nativePixels(layer:View):RectF{
        val box=if(nativeBox.isEmpty)RectF(.21f,.81f,.79f,1f) else RectF(nativeBox)
        return RectF(box.left*layer.width,box.top*layer.height,box.right*layer.width,box.bottom*layer.height)
    }
    private var sample:Bitmap?=null
    private val pixels by lazy{IntArray(128*72)}

    private fun hitBounds():Boolean{
        val layer=activeLayer
        if(layer==null){
            if(text.visibility!=VISIBLE&&picture.visibility!=VISIBLE)return false
            bounds.set(cue.x,cue.y,cue.x+cue.width*cue.scaleX,cue.y+cue.height*cue.scaleY)
            return !bounds.isEmpty
        }
        if(!nativeTrack())return false
        val hit=readNativeBounds(layer)
        if(!hit){
            // Black/empty readbacks occur on some GPUs. Only claim the expected caption band
            // while a subtitle track is selected. The two side rails remain available.
            bounds.set(nativePixels(layer))
        }
        layer.matrix.mapRect(bounds)
        bounds.offset(layer.left.toFloat(),layer.top.toFloat())
        return true
    }
    private val touchedBox=RectF()
    private fun readNativeBounds(layer:TextureView):Boolean{
        touchedBox.setEmpty()
        if(!layer.isAvailable)return false
        // LibVLC exposes no cue rectangles. Read only the small alpha mask on a touch,
        // never the video and never on the frame rendering path.
        val mask=sample?:Bitmap.createBitmap(128,72,Bitmap.Config.ARGB_8888).also{sample=it}
        if(runCatching{layer.getBitmap(mask)}.getOrNull()==null)return false
        mask.getPixels(pixels,0,128,0,0,128,72)
        var l=128;var t=72;var r=-1;var b=-1
        for(i in pixels.indices)if((pixels[i] ushr 24)>12){
            val x=i%128;val y=i/128
            l=minOf(l,x);t=minOf(t,y);r=maxOf(r,x);b=maxOf(b,y)
        }
        if(r<l||b<t||(b-t==71&&r-l==127))return false
        val dx=layer.width/128f;val dy=layer.height/72f
        bounds.set(l*dx,t*dy,(r+1)*dx,(b+1)*dy)
        touchedBox.set(l/128f,t/72f,(r+1)/128f,(b+1)/72f)
        return true
    }

    override fun onTouchEvent(event:MotionEvent):Boolean{
        val layer=activeLayer?:cue
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{
                if(pip||!enabledForDrag())return false
                val hit=hitBounds()
                val extra=a.dp(14)
                if(!placing&&(!hit||event.x !in bounds.left-extra..bounds.right+extra||event.y !in bounds.top-extra..bounds.bottom+extra))return false
                pointer=event.getPointerId(0);dragging=false
                downY=event.y
                originalY=layer.translationY
                parent?.requestDisallowInterceptTouchEvent(true)
                onPress()
                if(placing&&hit&&activeLayer!=null&&!touchedBox.isEmpty)nativeBox.set(touchedBox)
            }
            MotionEvent.ACTION_POINTER_DOWN->{
                if(pointer<0||!enabledForDrag()||pip||event.pointerCount!=2){finish(false);return true}
                pinchSpan=span(event)
                if(activeLayer!=null&&!touchedBox.isEmpty)nativeBox.set(touchedBox)
                originalPixels=text.textSize
                originalSize=a.prefs.getInt("fontSize",18).coerceIn(10,36)
                resized=originalSize
                onDrag()
            }
            MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP->{
                if(pointer<0)return true
                val i=event.findPointerIndex(pointer)
                if(i<0||pip||!enabledForDrag()){finish(false);return true}
                if(pinchSpan>0f&&event.pointerCount==2){
                    val size=(originalSize*span(event)/pinchSpan).roundToInt().coerceIn(10,36)
                    if(size!=resized){
                        resized=size
                        text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,originalPixels*size/originalSize)
                        requestLayout()
                    }
                    return true
                }
                if(placing){
                    custom=true
                    centerY=((event.getY(i)-safe.top)/safe.height()).coerceIn(0f,1f)
                    place()
                    if(event.actionMasked==MotionEvent.ACTION_UP)finish(true)
                    return true
                }
                val dy=event.getY(i)-downY
                if(!dragging&&abs(dy)>slop){
                    dragging=true
                    onDrag()
                }
                if(dragging){
                    layer.translationY=originalY+dy.coerceIn(safe.top-bounds.top,maxOf(safe.top-bounds.top,safe.bottom-bounds.bottom))
                }
                if(event.actionMasked==MotionEvent.ACTION_UP)finish(true)
            }
            MotionEvent.ACTION_POINTER_UP->finish(pinchSpan>0f&&!pip&&enabledForDrag())
            MotionEvent.ACTION_CANCEL->finish(false)
        }
        return true
    }
    private fun span(e:MotionEvent)=hypot(e.getX(0)-e.getX(1),e.getY(0)-e.getY(1)).coerceAtLeast(1f)

    private fun finish(commit:Boolean){
        if(pointer<0)return
        pointer=-1
        parent?.requestDisallowInterceptTouchEvent(false)
        val layer=activeLayer?:cue
        if(pinchSpan>0f){
            if(commit)a.set("fontSize",resized)
            else text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,originalPixels)
            pinchSpan=0f
            refresh(pip)
        }else if(commit&&(dragging||placing)){
            if(!placing){
                val y=bounds.centerY()+layer.translationY-originalY
                centerY=((y-safe.top)/safe.height()).coerceIn(0f,1f)
                if(activeLayer!=null&&!touchedBox.isEmpty)nativeBox.set(touchedBox)
            }
            custom=true
            a.prefs.edit().remove(POSITION_X)
                .putInt(POSITION_Y,(centerY*SCALE).roundToInt()).apply()
            requestLayout()
        }else{
            layer.translationY=originalY
            if(placing)refresh(pip)
            if(commit)onTap()
        }
        placing=false;dragging=false
        pending?.let{pending=null;show(it.lines,it.images)}
    }
}

