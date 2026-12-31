package dev.zoop.player

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

data class Palette(val name:String,val bg:Int,val panel:Int,val ink:Int,val muted:Int,val defaultAccent:Int?=null)
fun shade(hex:String)=Color.parseColor("#$hex")
// Keep existing preference IDs stable when adding paired solid themes.
val mixes=listOf(
    Palette("Mint & Ink",shade("F3F8F4"),shade("DBEEE5"),shade("14201C"),shade("456156"),shade("09634D")),
    Palette("Peach & Teal",shade("FFF1E5"),shade("FBD6C2"),shade("173431"),shade("70544B"),shade("00675E")),
    Palette("Lilac & Berry",shade("F5F1FF"),shade("E5DDF7"),shade("271D3B"),shade("66577C"),shade("A12654")),
    Palette("Denim & Peach",shade("0C192D"),shade("1D3150"),shade("FFF4EB"),shade("B6C8DE"),shade("FFB58B")),
    Palette("Plum & Lime",shade("20152C"),shade("3B2748"),shade("FFF7F8"),shade("D6BBD7"),shade("D5F59A")),
    Palette("Slate & Aqua",shade("111820"),shade("233341"),shade("F3F9FC"),shade("ADBFCE"),shade("78E9E3"))
)
val palettes=listOf(
    Palette("Graphite",shade("101113"),shade("212327"),Color.WHITE,shade("B7BAC3")),
    Palette("AMOLED",Color.BLACK,shade("1B1B1B"),shade("F1E1DD"),shade("D0C1BC"),shade("FFB5A0")),
    Palette("Ocean",shade("0A1824"),shade("142C40"),Color.WHITE,shade("ACCBDF"),shade("77D4FF")),
    Palette("Forest",shade("091B16"),shade("163329"),Color.WHITE,shade("B4CDBD"),shade("83E8AE")),
    Palette("Dusk",shade("1A1322"),shade("30243E"),Color.WHITE,shade("CFC1DE"),shade("D8B5FF")),
    Palette("Daylight",shade("FFF9F6"),shade("FCEAE2"),shade("231A16"),shade("63534C"),shade("904734")),
    Palette("Frosted · Follow system",Color.BLACK,shade("17171A"),Color.WHITE,shade("C4C5CC")),
    Palette("Material You",shade("16171B"),shade("212327"),Color.WHITE,shade("BDC6D9")),
    Palette("Frosted White",Color.WHITE,Color.WHITE,shade("151521"),shade("515461")),
    Palette("Frosted AMOLED",Color.BLACK,shade("151517"),Color.WHITE,shade("BFC0C8")),
    Palette("Liquid Glass",shade("06070D"),shade("1A1C26"),shade("F8F9FF"),shade("C2C6D3"),shade("81DDFF")),
    Palette("Pure White",Color.WHITE,shade("F2F3F7"),shade("10121A"),shade("535B71"),shade("10121A")),
    Palette("Pure Black",Color.BLACK,shade("141416"),Color.WHITE,shade("C1C4D0"),Color.WHITE),
    Palette("Pure Ivory",shade("FFFAF0"),shade("F4EBD9"),shade("322717"),shade("6E614C"),shade("905514")),
    Palette("Pure Mist",shade("F4F8FF"),shade("E5EDFB"),shade("14233E"),shade("53647D"),shade("2759AE")),
    Palette("Pure Mint",shade("F0FBF6"),shade("DCF1E7"),shade("10392D"),shade("446A5B"),shade("116D50")),
    Palette("Pure Midnight",shade("080F20"),shade("131F38"),shade("EFF4FF"),shade("A9BADC"),shade("96BFFF")),
    Palette("Pure Plum",shade("180E20"),shade("2B1A35"),shade("FFF2FF"),shade("D3B6D7"),shade("E5A3F0")),
    Palette("Pure Pine",shade("071A15"),shade("112F27"),shade("E7FFF5"),shade("A7CEBF"),shade("76E2BA"))
)+mixes
internal val lightAccents=listOf("A34400","006574","6536CD","B81759","34660C","181820").map(::shade)
val accentColors=listOf("FFBD55","54DFEF","BF9BFF","FF7187","C0F567","FFFFFF").map(::shade)
val accentNames=listOf("Solar","Glacier","Iris","Cherry","Volt","Mono")
const val MATCH=ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP=ViewGroup.LayoutParams.WRAP_CONTENT
fun Context.dp(v:Int)=(v*resources.displayMetrics.density).roundToInt()
fun View.pad(x:Int,y:Int=x){setPadding(context.dp(x),context.dp(y),context.dp(x),context.dp(y))}
fun LinearLayout.put(v:View,w:Int=MATCH,h:Int=WRAP,weight:Float=0f){addView(v,LinearLayout.LayoutParams(w,h,weight))}
fun View.click(action:()->Unit){
    isFocusable=true
    setOnClickListener{action()}
    if(this is ImageButton||this is TextView||this is LinearLayout)pressFeedback()
}
// Transform only the icon, leaving its touch target and surrounding layout in place.
internal fun View.wobble(angle:Float=7f){
    val ui=context as? Ui?:return
    if(!ui.moves||!isShown)return
    animate().cancel()
    rotation=angle
    scaleX=.86f;scaleY=.86f
    animate().rotation(0f).scaleX(1f).scaleY(1f).setDuration(325)
        .setInterpolator(android.view.animation.OvershootInterpolator(2.25f)).start()
}
fun View.pressFeedback(){
    val ui=context as? Ui?:return
    setOnTouchListener{v,e->
        if(ui.moves)when(e.actionMasked){
            MotionEvent.ACTION_DOWN->v.animate().scaleX(.953f).scaleY(.953f).setDuration(80)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_UP->v.animate().scaleX(1f).scaleY(1f).setDuration(210)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
        }
        false
    }
    setOnHoverListener{v,e->
        if(ui.moves&&e.actionMasked!=MotionEvent.ACTION_HOVER_MOVE){
            val scale=if(e.actionMasked==MotionEvent.ACTION_HOVER_ENTER)1.035f else 1f
            v.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
        }
        false
    }
}
internal fun TextView.gestureDigits(){
    background=null
    setTextSize(TypedValue.COMPLEX_UNIT_SP,14f)
    setTextColor(0xC8FFFFFF.toInt())
    typeface=Typeface.create(Typeface.DEFAULT,900,false)
    fontFeatureSettings="tnum"
    includeFontPadding=false
    gravity=Gravity.CENTER
    setShadowLayer(2.5f,0f,1f,0x88000000.toInt())
}
fun View.hideScrollBars(){
    isVerticalScrollBarEnabled=false
    isHorizontalScrollBarEnabled=false
    scrollIndicators=0
}
fun Context.round(color:Int,r:Int=12)=GradientDrawable().apply{setColor(color);cornerRadius=dp(r).toFloat()}
fun Context.popup(s:String){Toast.makeText(this,s,Toast.LENGTH_SHORT).show()}
open class Ui:Activity(){
    val prefs by lazy{getSharedPreferences("zoop",MODE_PRIVATE)}
    val moves get()=!flag("reduceMotion")&&android.animation.ValueAnimator.areAnimatorsEnabled()
    val themeIndex get()=prefs.getInt("theme",10).coerceIn(palettes.indices)
    val liquid get()=themeIndex==10
    val solid get()=themeIndex>=11
    val glass get()=themeIndex==6||themeIndex in 8..10
    val white get()=themeIndex==8||themeIndex==11||(themeIndex==6&&!resources.configuration.isNightModeActive)
    val light get()=white||themeIndex==5||solid&&Color.luminance(palette.bg)>.5f
    val onPlayerPanel get()=palette.ink
    val playerAccent get()=when{
        !light->glow
        flag("systemControls")->getColor(android.R.color.system_accent1_700)
        prefs.contains("skin")->lightAccents[skinIndex]
        else->accent
    }
    fun navButton(res:Int,description:String,action:()->Unit)=glyph(res,description,libraryColors().icons,action).apply{
        background=RippleDrawable(ColorStateList.valueOf(0x28888888),null,round(Color.WHITE,26))
        pad(13)
    }
    fun updateSystemBars(){
        val mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if(light)mask else 0,mask)
    }
    private val dynamic by lazy { Palette("Material You",getColor(android.R.color.system_neutral1_900),
        getColor(android.R.color.system_neutral2_800),getColor(android.R.color.system_neutral1_50),
        getColor(android.R.color.system_neutral2_200)) }
    internal fun paletteFor(index:Int)=when(index){
        6->palettes[if(resources.configuration.isNightModeActive)9 else 8]
        7->dynamic
        else->palettes[index]
    }
    val palette get()=paletteFor(themeIndex)
    val accentIndex get()=prefs.getInt("accent",if(liquid)1 else 0).coerceIn(accentNames.indices)
    val skinIndex get()=prefs.getInt("skin",if(liquid)1 else 0).coerceIn(accentNames.indices)
    internal fun themeAccent(index:Int,custom:Boolean=prefs.contains("accent")):Int{
        val p=paletteFor(index)
        if(!custom){
            p.defaultAccent?.let{return it}
            if(index==7)return getColor(android.R.color.system_accent1_200)
        }
        val options=if(Color.luminance(p.bg)>.5f)lightAccents else accentColors
        return options[if(custom)accentIndex else 0]
    }
    val accent get()=themeAccent(themeIndex)
    internal val themeGlow get()=if(light)blend(accent,Color.WHITE,.64f) else accent
    val glow get()=when{
        flag("systemControls")->getColor(android.R.color.system_accent1_200)
        prefs.contains("skin")->accentColors[skinIndex]
        else->themeGlow
    }
    fun backdrop():Drawable {
        if(!glass||(!white&&!liquid))return ColorDrawable(palette.bg)
        fun light(x:Float,y:Float,r:Int,c:Int)=GradientDrawable().apply{
            gradientType=GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(x,y);gradientRadius=dp(r).toFloat()
            colors=intArrayOf(c,c and 0x00FFFFFF)
        }
        if(liquid)return LayerDrawable(arrayOf(ColorDrawable(palette.bg),
            light(.04f,.08f,330,0x8A4933A9.toInt()),light(1.14f,.29f,285,0x803B6DA9.toInt()),
            light(-.18f,.79f,310,0x75322D85),light(.92f,1.08f,255,0x8F23517B.toInt())))
        return LayerDrawable(arrayOf(ColorDrawable(shade("F5F6FB")),
            light(.02f,.04f,310,0x32FFB05D),light(1.06f,.4f,290,0x328C93FF),
            light(-.12f,.78f,250,0x3340DCCB),light(.87f,1.12f,270,0x25F77DB6)))
    }
    fun surface(radius:Int,fallbackColor:Int):GradientDrawable =
        if(!glass)round(if(solid||light)palette.panel else fallbackColor,radius) else GradientDrawable(GradientDrawable.Orientation.TL_BR,
            if(liquid)intArrayOf(0xF22E303B.toInt(),0xEB191A23.toInt(),0xF010111B.toInt())
            else if(white)intArrayOf(0xFAFFFFFF.toInt(),0xE9F8F9FF.toInt(),0xF2FFFFFF.toInt())
            else intArrayOf(0xE6262629.toInt(),0xDC131315.toInt(),0xED0D0D0F.toInt())).apply{
            cornerRadius=dp(radius).toFloat();setStroke(if(liquid)1 else dp(1),if(white)0x9AFFFFFF.toInt()else 0x2AFFFFFF)
        }
    fun frost(radius:Int,tint:Int?=null):GradientDrawable {
        if(!glass)return round(palette.panel,radius).apply{if(tint!=null)setStroke(dp(2),tint)}
        val rgb=(tint?:Color.WHITE) and 0xFFFFFF
        val stops=when{
            tint!=null->intArrayOf(rgb or 0x35000000,rgb or 0x16000000)
            liquid->intArrayOf(0x26DBDEFF,0x126C738B,0x19A8B1D2)
            white->intArrayOf(0xF5FFFFFF.toInt(),0xBFFFFFFF.toInt())
            else->intArrayOf(0x23FFFFFF,0x0CFFFFFF)
        }
        return GradientDrawable(GradientDrawable.Orientation.TL_BR,stops).apply{
            cornerRadius=dp(radius).toFloat()
            setStroke(if(liquid)1 else dp(1),if(liquid&&tint==null)0x36FFFFFF else if(tint==null&&white)0xEAFFFFFF.toInt() else rgb or 0x29_000000)
        }
    }
    // Translucency belongs to the small floating surfaces, never to the video.
    fun floatingSurface(radius:Int,player:Boolean=false):Drawable {
        if(!glass||liquid)return surface(radius,palette.panel)
        val bright=light
        val base=palette.panel
        val panel=round((base and 0xffffff) or (if(player)0xCE000000.toInt() else 0xDF000000.toInt()),radius)
        panel.setStroke(dp(1),if(bright)0x26000000 else 0x35FFFFFF)
        return panel
    }
    fun blurBehind(w:Window){
        if(glass && windowManager.isCrossWindowBlurEnabled){
            w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            w.attributes=w.attributes.apply{blurBehindRadius=dp(if(liquid)14 else 10)}
        }
    }
    open var dialog:Dialog?=null
    fun flag(key:String,default:Boolean=false)=prefs.getBoolean(key,default)
    fun set(key:String,v:Boolean){prefs.edit().putBoolean(key,v).apply()}
    fun set(key:String,v:Int){prefs.edit().putInt(key,v).apply()}
    fun set(key:String,v:String){prefs.edit().putString(key,v).apply()}
    fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    fun row()=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;orientation=LinearLayout.HORIZONTAL}
    fun label(t:String,sp:Int=15,color:Int=palette.ink,strong:Boolean=false)=TextView(this).apply{
        text=localize(t);textSize=sp.toFloat();setTextColor(color);gravity=Gravity.CENTER_VERTICAL
        if(strong)typeface=Typeface.create(Typeface.DEFAULT,650,false)
    }
    fun glyph(res:Int,desc:String,color:Int=palette.ink,action:()->Unit)=ImageButton(this).apply{
        contentDescription=localize(desc);setImageResource(res);setColorFilter(color);background=RippleDrawable(ColorStateList.valueOf(0x35FFFFFF),null,round(Color.WHITE,28))
        pad(10);scaleType=ImageView.ScaleType.FIT_CENTER;minimumWidth=dp(44);minimumHeight=dp(44);click(action)
    }
    fun pill(t:String,selected:Boolean=false,action:()->Unit)=label(t,14,if(selected)palette.bg else palette.ink,true).apply{
        background=if(glass&&!selected)frost(24) else round(if(selected)accent else palette.panel,if(glass)24 else 14)
        gravity=Gravity.CENTER;pad(17,9);minHeight=dp(48);click(action)
    }
    fun tile(title:String,desc:String="",res:Int=0,selected:Boolean=false,action:()->Unit):View{
        val r=row().apply{pad(12,7);minimumHeight=dp(54)}
        if(res!=0)r.put(ImageView(this).apply{setImageResource(res);setColorFilter(accent)},dp(25),dp(25))
        r.put(column().apply{
            pad(12,3);put(label(title,16,if(selected)accent else palette.ink,true))
            if(desc.isNotEmpty())put(label(desc,13,palette.muted).apply{pad(0,2)})
        },0,WRAP,1f)
        if(selected)r.put(ImageView(this).apply{setImageResource(R.drawable.ic_check);setColorFilter(accent)},dp(22),dp(22))
        r.background=RippleDrawable(ColorStateList.valueOf(0x25AAAAAA),if(selected)frost(16,accent) else null,round(Color.WHITE,16))
        r.click{dialog?.dismiss();action()};return r
    }
    fun slider(value:Int,maximum:Int,changed:(Int)->Unit)=SeekBar(this).apply{
        max=maximum;progress=value;minimumHeight=dp(42)
        progressTintList=ColorStateList.valueOf(accent);thumbTintList=ColorStateList.valueOf(accent)
        progressBackgroundTintList=ColorStateList.valueOf(if(light)0x38242735 else 0x48FFFFFF)
        setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(v:SeekBar,p:Int,user:Boolean){if(user)changed(p)}
            override fun onStartTrackingTouch(v:SeekBar){}
            override fun onStopTrackingTouch(v:SeekBar){}
        })
    }
    fun sheet(title:String,build:LinearLayout.()->Unit)=sheet(title,false,build)
    fun sheet(title:String,secure:Boolean,build:LinearLayout.()->Unit){
        if(isFinishing||isDestroyed)return
        dialog?.dismiss()
        val dlg=Dialog(this,android.R.style.Theme_Material_NoActionBar)
        dialog=dlg
        val outer=column().apply{
            background=surface(25,palette.panel)
            pad(10,8)
            put(View(context).apply{background=round(if(light)0x33000000 else 0x48FFFFFF,3)},dp(34),dp(4))
            (getChildAt(0).layoutParams as LinearLayout.LayoutParams).apply{gravity=Gravity.CENTER_HORIZONTAL;bottomMargin=dp(5)}
        }
        outer.layoutDirection=if(prefs.getInt("language",0)==0)View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_RTL
        val header=row()
        header.put(label(title,20,palette.ink,true).apply{pad(13,8)},0,WRAP,1f)
        header.put(glyph(R.drawable.ic_x,"Close"){dlg.dismiss()},dp(46),dp(46))
        outer.put(header)
        val body=column().apply{build();pad(2,5)}
        val scroller=ScrollView(this).apply{hideScrollBars();addView(body)}
        outer.put(scroller,MATCH,WRAP)
        dlg.setContentView(outer)
        dlg.setCanceledOnTouchOutside(true)
        val window=dlg.window!!
        if(secure||this.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        window.attributes=window.attributes.apply{y=dp(10)}
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(if(glass).37f else .56f)
        blurBehind(window)
        window.setWindowAnimations(if(moves)R.style.RiffwrenPanelMotion else 0)
        dlg.setOnDismissListener{if(dialog==dlg)dialog=null}
        dlg.show()
        val bounds=windowManager.currentWindowMetrics.bounds
        val width=minOf(dp(500),bounds.width()-dp(24))
        val maxH=bounds.height()-dp(84)
        outer.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(maxH,View.MeasureSpec.AT_MOST))
        window.setLayout(width,minOf(outer.measuredHeight,maxH))
    }
    fun options(title:String,values:List<String>,index:Int,choose:(Int)->Unit){
        sheet(title){values.forEachIndexed{i,v->put(tile(v,selected=i==index){choose(i)})}}
    }
    fun onOff(t:String,key:String,default:Boolean=false,again:()->Unit)=tile(t,if(flag(key,default))"On" else "Off",selected=flag(key,default)){
        set(key,!flag(key,default));again()
    }
}
fun TextView.oneLine(){maxLines=1;ellipsize=TextUtils.TruncateAt.END}
