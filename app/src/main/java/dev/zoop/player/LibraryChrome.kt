package dev.zoop.player

import android.graphics.*
import android.graphics.drawable.*
import android.transition.*
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

/** Library chrome follows the chosen theme without tinting video or artwork. */
internal data class LibraryColors(
    val header:Int,val page:Int,val folder:Int,val text:Int,val icons:Int,
    val selection:Int,val highlight:Int
)

internal fun Ui.libraryColors():LibraryColors{
    val p=palette
    val custom=prefs.contains("accent")
    val colors=when(themeIndex){
        1->LibraryColors(shade("121212"),Color.BLACK,shade("1B1B1B"),shade("F1E1DD"),
            shade("DFCBC5"),shade("5B3E36"),shade("FFB5A0"))
        5->LibraryColors(shade("FCEAE2"),shade("FFF9F6"),shade("F5E5DE"),shade("231A16"),
            shade("53443D"),shade("FFDBD0"),shade("904734"))
        else->{
            val top=when{
                liquid->shade("191C2C")
                white->if(solid)shade("F2F3F7") else shade("ECEFF8")
                else->p.panel
            }
            val sheet=when{
                liquid->0x6B060810
                glass&&light->0xDEFFFFFF.toInt()
                glass->0xCA000000.toInt()
                else->p.bg
            }
            val face=when{
                liquid->shade("343950")
                white->shade("E3E7F1")
                else->p.panel
            }
            LibraryColors(top,sheet,face,p.ink,blend(p.ink,p.muted,.35f),
                blend(top,accent,if(light).17f else .25f),accent)
        }
    }
    if(!custom||(themeIndex!=1&&themeIndex!=5))return colors
    return colors.copy(selection=blend(colors.header,accent,if(light).17f else .25f),highlight=accent)
}

internal fun blend(base:Int,accent:Int,amount:Float):Int{
    fun mix(x:Int,y:Int)=(x+(y-x)*amount).toInt()
    return Color.rgb(mix(Color.red(base),Color.red(accent)),mix(Color.green(base),Color.green(accent)),
        mix(Color.blue(base),Color.blue(accent)))
}

/** Shared by the dock, folders and style previews for one library theme. */
internal class LibraryStyle(a:Ui,folderColor:FolderColor=a.folderColor){
    private val p=a.palette
    private val custom=a.prefs.contains("accent")
    val mint=a.themeIndex==19&&!custom
    val glass=a.glass
    private val pairedLight=a.themeIndex in 19..21
    val base=if(pairedLight)p.ink else p.panel
    val transport=if(pairedLight)Color.WHITE else p.ink
    val inactive=if(mint)shade("C9DDD4") else blend(base,transport,.82f)
    val divider=if(mint)shade("40504A") else blend(base,transport,.22f)
    private val tone=when{
        custom->a.accent
        a.themeIndex==19->shade("8FE3BF")
        a.themeIndex==20->shade("FFBD97")
        a.themeIndex==21->shade("F8AAC7")
        else->a.accent
    }
    val selected=if(pairedLight&&custom)blend(tone,Color.WHITE,.55f) else tone
    val badge=if(Color.luminance(selected)<.38f)blend(selected,Color.WHITE,.65f) else selected
    val badgeInk=if(mint)shade("0D2B21") else if(Color.luminance(base)<.1f)base else shade("10131A")
    val selectedInk=if(Color.luminance(selected)>.22f)badgeInk else Color.WHITE
    private fun themedFolders()=if(mint)arrayOf(
        Stack(shade("2C5547"),shade("718C85"),shade("B2BFB6")),
        Stack(shade("2E4A5F"),shade("768791"),shade("ADBBBC")),
        Stack(shade("4B435B"),shade("848391"),shade("B8B9BB")),
        Stack(shade("514A37"),shade("89877A"),shade("BABBB5"))
    )else{
        val hsv=FloatArray(3)
        Color.colorToHSV(tone,hsv)
        // Shift around the theme hue while keeping the white play mark readable.
        val hue=hsv[0]
        val saturation=(hsv[1]*.73f).coerceAtMost(.65f)
        intArrayOf(0,32,-38,68).mapIndexed{index,shift->
            hsv[0]=(hue+shift+360f)%360f
            hsv[1]=saturation
            hsv[2]=if(saturation<.07f).28f+index*.075f else .46f+index*.035f
            val front=blend(Color.HSVToColor(hsv),base,.12f)
            Stack(front,blend(front,badge,.35f),blend(front,badge,.64f))
        }.toTypedArray()
    }
    val folders=when(folderColor){
        FolderColor.VARIETY->themedFolders()
        FolderColor.THEME->arrayOf(themedFolders().first())
        else->{
            val front=folderColor.fill
            val depth=if(Color.luminance(front)>.45f)shade("172336") else Color.WHITE
            arrayOf(Stack(front,blend(front,depth,.24f),blend(front,depth,.46f)))
        }
    }
    class Stack(val front:Int,val second:Int,val last:Int)
}

/** Only record the strip of the scrolling library visible behind the dock.
 * The live video surface is a sibling of the library and never sampled. */
internal class GlassStrip(private val a:Ui,private val source:View,private val backing:View,private val header:Boolean=false):View(a){
    private val origin=IntArray(2)
    private val here=IntArray(2)
    private val onScroll=ViewTreeObserver.OnScrollChangedListener{invalidate()}
    private val layout=OnLayoutChangeListener{_,_,_,_,_,_,_,_,_->invalidate()}
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        if(w<=0||h<=0)return
        val radius=a.dp(if(header)14 else if(a.liquid)8 else 12).toFloat()
        val blur=RenderEffect.createBlurEffect(radius,radius,Shader.TileMode.CLAMP)
        if(header||!a.liquid){setRenderEffect(blur);return}
        // A pill-shaped lens. Bend the backdrop only around the curved edge.
        // Highlights respond to the surface normal, independently of icon opacity.
        val lens=runCatching{
            val shader=RuntimeShader("""
                uniform shader scene;
                uniform float2 extent;
                half4 main(float2 p) {
                    float r = extent.y * 0.5;
                    float2 q = p - extent * 0.5;
                    float cap = max(extent.x * 0.5 - r, 0.0);
                    float2 v = q - float2(clamp(q.x, -cap, cap), 0.0);
                    float2 normal = v / max(length(v), 0.01);
                    float depth = clamp((r - length(v)) / r, 0.0, 1.0);
                    float edge = 1.0 - smoothstep(0.0, 0.40, depth);
                    float2 uv = p - normal * (r * 0.46 * edge * edge);
                    half3 rgb = scene.eval(uv).rgb;
                    half luma = dot(rgb, half3(0.2126, 0.7152, 0.0722));
                    rgb = clamp(mix(half3(luma), rgb, 1.32), 0.0, 1.0);
                    float shine = pow(abs(dot(normal, float2(0.55, 0.835))), 6.0);
                    float gleam = (0.035 + 0.34 * shine) * (1.0 - smoothstep(0.0, 0.13, depth));
                    return half4(mix(rgb, half3(1.0), half(gleam)), 1.0);
                }
            """)
            shader.setFloatUniform("extent",w.toFloat(),h.toFloat())
            RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(shader,"scene"),blur)
        }.getOrDefault(blur)
        setRenderEffect(lens)
    }
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        viewTreeObserver.addOnScrollChangedListener(onScroll)
        source.addOnLayoutChangeListener(layout)
    }
    override fun onDetachedFromWindow(){
        if(viewTreeObserver.isAlive)viewTreeObserver.removeOnScrollChangedListener(onScroll)
        source.removeOnLayoutChangeListener(layout)
        super.onDetachedFromWindow()
    }
    // Paint a complete background into the lens so unblurred text cannot bleed
    // through the transparent parts of the library. Never sample the dock itself.
    private fun record(canvas:Canvas){
        getLocationInWindow(here)
        fun layer(view:View){
            view.getLocationInWindow(origin)
            val save=canvas.save()
            canvas.translate((origin[0]-here[0]).toFloat(),(origin[1]-here[1]).toFloat())
            view.draw(canvas)
            canvas.restoreToCount(save)
        }
        layer(backing)
        layer(source)
    }
    private var preview:Bitmap?=null
    private val filter=Paint(Paint.FILTER_BITMAP_FLAG)
    private val dest=Rect()
    private val dockClip=Path()
    override fun onDraw(canvas:Canvas){
        if(source.width==0||!source.isShown||width==0||height==0)return
        if(canvas.isHardwareAccelerated){record(canvas);return}
        // Software canvases ignore RenderEffect. Sample just this strip at a low
        // resolution and interpolate it back to produce a diffused backdrop.
        val w=maxOf(1,width/a.dp(9))
        val h=maxOf(1,height/a.dp(9))
        val small=preview?.takeIf{it.width==w&&it.height==h}
            ?:Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also{preview=it}
        val capture=Canvas(small)
        capture.scale(w.toFloat()/width,h.toFloat()/height)
        record(capture)
        // Software rendering skips the dock's clipToOutline.
        if(dest.width()!=width||dest.height()!=height){
            dest.set(0,0,width,height)
            if(!header){
                dockClip.rewind()
                dockClip.addRoundRect(0f,0f,width.toFloat(),height.toFloat(),height*.5f,height*.5f,Path.Direction.CW)
            }
        }
        val save=canvas.save()
        if(!header)canvas.clipPath(dockClip)
        canvas.drawBitmap(small,null,dest,filter)
        canvas.restoreToCount(save)
    }
}

internal fun Ui.glassSurface(radius:Int,base:Int):GradientDrawable{
    if(!glass)return round(base,radius)
    val flat=radius==0
    val shades=when{
        liquid&&flat->intArrayOf(0xCF090B14.toInt(),0xAD0C0F1A.toInt(),0x870C101B.toInt())
        liquid->intArrayOf(0x30FFFFFF,0x14667C9C,0x17243550,0x1CD7DEFF)
        flat&&light->intArrayOf(0xBDFFFFFF.toInt(),0x85F8FAFF.toInt(),0x68F7F9FF)
        flat->intArrayOf(0xB0171B28.toInt(),0x85151822.toInt(),0x66131A27)
        light->intArrayOf(0xACFFFFFF.toInt(),0x5AFFFFFF,0x68FAFAF7,0x90FFFFFF.toInt())
        else->intArrayOf(0x803A3B3F.toInt(),0x68181A1C,0x78171719,0x803B3C3D.toInt())
    }
    return GradientDrawable(if(flat)GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.TL_BR,shades).apply{
        cornerRadius=dp(radius).toFloat()
        if(!flat)setStroke(if(liquid)1 else dp(1),if(liquid)0x42FFFFFF else if(light)0xE0FFFFFF.toInt() else 0x63FFFFFF)
    }
}

/** The selected tab expands in place while the transport control stays at the end. */
internal class LibraryDock(
    private val a:Ui,private val style:LibraryStyle,source:View,backing:View,
    active:Int,previous:Int,inFolder:Boolean,select:(Int)->Unit,resume:()->Unit
):FrameLayout(a){
    private val bar=a.row().apply{pad(8)}
    private val hasAudio=a.flag("showMusic",true)||active==1
    private val hasPlayback=a.flag("resumeButton",true)
    private val resumeTitle=if(inFolder)"Resume in this folder" else "Resume last video"
    private val button=a.glyph(R.drawable.ic_play,resumeTitle,style.base,resume).apply{
        background=RippleDrawable(android.content.res.ColorStateList.valueOf(0x40888888),a.round(style.transport,24),null)
        pad(14)
        tooltipText=contentDescription
    }
    fun playback(playing:Boolean,audio:Boolean){
        val title=a.localize(when{playing->"Pause";audio->"Play";else->resumeTitle})
        if(button.contentDescription==title)return
        button.contentDescription=title
        button.tooltipText=title
        button.setImageResource(if(playing)R.drawable.dock_pause else R.drawable.ic_play)
        button.pad(if(playing)15 else 14)
        button.wobble(if(playing)-9f else 9f)
    }

    private inner class Tab(index:Int,name:String,icon:Int,active:Int,select:(Int)->Unit):LinearLayout(a){
        private val symbol=ImageView(a).apply{setImageResource(icon)}
        private val caption=a.label(name,14,style.selectedInk,true).apply{
            oneLine();includeFontPadding=false;gravity=Gravity.CENTER_VERTICAL
            typeface=Typeface.create(Typeface.DEFAULT,700,false)
            setPaddingRelative(a.dp(9),0,0,0)
            importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val labelWidth=kotlin.math.ceil(caption.paint.measureText(caption.text.toString())).toInt()+a.dp(10)
        private val restingOffset=a.dp(if((index==0) xor (a.prefs.getInt("language",0)!=0))-3 else 3)
        val tabWidth=if(index!=active)a.dp(54) else maxOf(a.dp(if(index==0)110 else 102),labelWidth+a.dp(50))
            .coerceAtMost(a.dp(160))
        init{
            gravity=Gravity.CENTER
            orientation=HORIZONTAL
            isSelected=index==active
            contentDescription=caption.text
            symbol.setColorFilter(if(isSelected)style.selectedInk else style.inactive)
            symbol.translationX=if(isSelected)0f else restingOffset.toFloat()
            caption.visibility=if(isSelected)VISIBLE else GONE
            put(symbol,a.dp(20),a.dp(20))
            put(caption,minOf(labelWidth,tabWidth-a.dp(32)),MATCH)
            click{if(isSelected)symbol.wobble();select(index)}
        }
        fun transition(t:Float,wave:Float){
            val amount=(if(isSelected)t else 1f-t).coerceIn(0f,1f)
            symbol.setColorFilter(blend(style.inactive,style.selectedInk,amount))
            if(isSelected){
                val direction=if(layoutDirection==LAYOUT_DIRECTION_RTL)-1 else 1
                symbol.translationX=direction*labelWidth*.5f*(1f-t)
                symbol.rotation=wave*10f*direction
                symbol.scaleX=1f+wave*.12f
                symbol.scaleY=1f+wave*.12f
                caption.alpha=((t-.45f)*2f).coerceIn(0f,1f)
            }
        }
    }

    private var shift:android.animation.ValueAnimator?=null
    init{
        background=a.round(style.base,32).apply{
            if(!style.mint&&!style.glass)setStroke(1,blend(style.base,style.transport,.16f))
        }
        if(style.glass){
            clipToOutline=true
            addView(GlassStrip(a,source,backing).apply{alpha=if(a.liquid).48f else .3f},MATCH,MATCH)
            addView(View(a).apply{background=a.glassSurface(32,style.base)},MATCH,MATCH)
        }
        isClickable=true
        val video=Tab(0,"Videos",R.drawable.dock_video_filled,active,select)
        val audio=Tab(1,"Audio",R.drawable.dock_audio,active,select).apply{if(!hasAudio)visibility=GONE}
        val tabs=object:LinearLayout(a){
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=this@LibraryDock.style.selected}
            var progress=0f
            fun update(t:Float,wave:Float){
                progress=if(active==1)t else 1f-t
                video.transition(t,wave)
                audio.transition(t,wave)
                invalidate()
            }
            override fun dispatchDraw(canvas:Canvas){
                val x=(video.left+(audio.left-video.left)*progress).coerceAtLeast(0f)
                val end=(video.right+(audio.right-video.right)*progress).coerceAtMost(width.toFloat())
                val r=height*.5f
                canvas.drawRoundRect(x,0f,end,height.toFloat(),r,r,paint)
                super.dispatchDraw(canvas)
            }
        }
        tabs.put(video,video.tabWidth,MATCH)
        tabs.put(audio,audio.tabWidth,MATCH)
        bar.put(tabs,WRAP,a.dp(48))
        val controls=a.row().apply{
            if(!hasPlayback)visibility=GONE
            addView(View(a).apply{background=a.round(style.divider,1)},
                LinearLayout.LayoutParams(a.dp(1),a.dp(24)).apply{
                    marginStart=a.dp(10);marginEnd=a.dp(10)
                })
            put(button,a.dp(48),a.dp(48))
        }
        bar.put(controls,WRAP,a.dp(48))
        addView(bar,WRAP,MATCH)
        if(hasAudio&&active!=previous&&a.moves){
            // Fixed geometry avoids remeasuring the library and rebuilding the
            // glass shader on each frame of the settling animation.
            tabs.update(0f,0f)
            val spring=android.view.animation.OvershootInterpolator(1.5f)
            shift=android.animation.ValueAnimator.ofFloat(0f,1f).apply{
                duration=345
                interpolator=android.view.animation.LinearInterpolator()
                addUpdateListener{
                    val fraction=it.animatedFraction
                    val wave=kotlin.math.sin(fraction*3*Math.PI).toFloat()*(1f-fraction)
                    tabs.update(spring.getInterpolation(fraction),wave)
                }
                start()
            }
        }else tabs.update(1f,0f)
    }
    override fun onMeasure(w:Int,h:Int){
        // The blur layers follow the buttons, even while the selected tab expands.
        if(!style.glass){super.onMeasure(w,h);return}
        measureChild(bar,w,h)
        super.onMeasure(MeasureSpec.makeMeasureSpec(bar.measuredWidth,MeasureSpec.EXACTLY),h)
    }
    override fun onDetachedFromWindow(){
        shift?.cancel()
        super.onDetachedFromWindow()
    }
}

internal data class LibraryAction(val title:String,val icon:Int,val selected:Boolean=false,val run:()->Unit)

internal fun MainActivity.openTools(anchor:View,grid:Boolean,layout:(Boolean)->Unit,collections:()->Unit,more:()->Unit,actions:List<LibraryAction>){
    val width=minOf(dp(if(resources.configuration.fontScale>1.25f)316 else 272),root.width-insets.left-insets.right-dp(24)).coerceAtLeast(1)
    val panel=column().apply{layoutDirection=root.layoutDirection;pad(10);background=surface(24,palette.panel)}
    val scroll=ScrollView(this).apply{hideScrollBars();addView(panel)}
    val popup=PopupWindow(scroll,width,WRAP,true).apply{
        isOutsideTouchable=true
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        elevation=dp(14).toFloat()
        if(moves){
            enterTransition=TransitionSet().apply{addTransition(Fade());addTransition(ChangeBounds());duration=145}
            exitTransition=Fade().setDuration(100)
        }else{enterTransition=null;exitTransition=null;animationStyle=0}
    }
    fun View.action(block:()->Unit){
        foreground=RippleDrawable(android.content.res.ColorStateList.valueOf(0x25888888),null,round(Color.WHITE,16))
        click{popup.dismiss();block()}
    }
    fun icon(res:Int,ink:Int)=ImageView(this).apply{setImageResource(res);setColorFilter(ink)}
    val tint=accent
    val shortcuts=row()
    for(item in listOf(LibraryAction("Collections",R.drawable.ic_librarybig,run=collections),LibraryAction("More",R.drawable.library_more,run=more))){
        if(shortcuts.childCount>0)shortcuts.put(Space(this),dp(8),1)
        shortcuts.put(column().apply{
            background=round((tint and 0xFFFFFF) or (if(light)0x15000000 else 0x1D000000),16)
            gravity=Gravity.CENTER;pad(4,11);minimumHeight=dp(74)
            put(icon(item.icon,tint),dp(24),dp(24))
            put(label(item.title,14,palette.ink,true).apply{gravity=Gravity.CENTER;setPadding(0,dp(5),0,0)})
            action(item.run)
        },0,WRAP,1f)
    }
    panel.put(shortcuts)
    panel.put(Space(this),1,dp(10))
    panel.put(row().apply{
        pad(3);background=round(if(light)0x0D000000 else 0x0FFFFFFF,17)
        for(chooseGrid in listOf(true,false)){
            val on=chooseGrid==grid
            val ink=if(on)tint else palette.muted
            put(row().apply{
                gravity=Gravity.CENTER;isSelected=on;minimumHeight=dp(44)
                if(on)background=round(if(light)Color.WHITE else 0x18FFFFFF,14)
                put(icon(if(chooseGrid)R.drawable.ic_layoutgrid else R.drawable.ic_rows3,ink),dp(17),dp(17))
                put(label(if(chooseGrid)"Grid view" else "List view",13,ink,on).apply{
                    setPaddingRelative(dp(6),0,0,0)
                },WRAP,WRAP)
                action{if(!on)layout(chooseGrid)}
            },0,WRAP,1f)
        }
    })
    panel.put(Space(this),1,dp(6))
    actions.forEachIndexed{i,item->
        if(i==2)panel.addView(View(this).apply{
            setBackgroundColor(if(light)0x15000000 else 0x20FFFFFF)
        },LinearLayout.LayoutParams(MATCH,1).apply{setMargins(dp(10),dp(3),dp(10),dp(3))})
        val color=if(item.selected)tint else palette.ink
        panel.put(row().apply{
            gravity=Gravity.CENTER_VERTICAL
            pad(12,6);minimumHeight=dp(48);isSelected=item.selected
            put(icon(item.icon,if(item.selected)tint else palette.muted),dp(20),dp(20))
            put(label(item.title,15,color).apply{setPaddingRelative(dp(14),0,0,0)},0,WRAP,1f)
            if(item.selected)put(icon(R.drawable.ic_check,tint),dp(17),dp(17))
            action(item.run)
        })
    }
    popup.showAsDropDown(anchor,0,dp(3),Gravity.END)
}

/** Intercept a horizontal drag only after distinguishing it from a list scroll. */
internal enum class MusicPage(val title:String){TRACKS("Tracks"),FOLDERS("Folders"),ARTISTS("Artists")}

internal class AudioPages(val a:MainActivity,val page:MusicPage,private val canSwipe:()->Boolean,val choose:(MusicPage)->Unit):FrameLayout(a){
    private var x0=0f
    private var y0=0f
    private var vertical=false
    private val slop=ViewConfiguration.get(a).scaledTouchSlop
    override fun onInterceptTouchEvent(e:MotionEvent):Boolean{
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                x0=e.x;y0=e.y;vertical=false
                getChildAt(0)?.apply{animate().cancel();translationX=0f}
            }
            MotionEvent.ACTION_MOVE->{
                val dx=kotlin.math.abs(e.x-x0)
                val dy=kotlin.math.abs(e.y-y0)
                if(dy>slop&&dy>=dx)vertical=true
                if(!vertical&&dx>slop*1.5f&&dx>dy*1.5f&&canSwipe())return true
            }
        }
        return false
    }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        val dx=e.x-x0
        val next=if(layoutDirection==LAYOUT_DIRECTION_RTL)dx>0 else dx<0
        val target=MusicPage.entries.getOrNull(page.ordinal+if(next)1 else -1)
        val list=getChildAt(0)?:return false
        if(!canSwipe()){list.translationX=0f;return false}
        if(e.actionMasked==MotionEvent.ACTION_MOVE&&a.moves)list.translationX=dx*(if(target!=null).36f else .08f)
        if(e.actionMasked==MotionEvent.ACTION_CANCEL||e.actionMasked==MotionEvent.ACTION_UP){
            if(e.actionMasked==MotionEvent.ACTION_UP&&target!=null&&kotlin.math.abs(dx)>minOf(width*.17f,a.dp(52).toFloat()))choose(target)
            else list.animate().translationX(0f).setDuration(if(a.moves)140L else 0L).start()
        }
        return true
    }
}
