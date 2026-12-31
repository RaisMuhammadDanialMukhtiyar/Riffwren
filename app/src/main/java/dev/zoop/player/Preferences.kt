package dev.zoop.player

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.SeekBar
import android.widget.Switch

internal enum class PreferencePage(val title:String,val detail:String,val icon:Int){
    ROOT("Settings","",R.drawable.ic_settings),
    THEMES("Appearance and themes","Colors, backgrounds and player style",R.drawable.ic_palette),
    VIDEO("Video playback","Speed, resume and frame rate",R.drawable.ic_clapperboard),
    AUDIO("Audio playback","Equalizer, background audio and balance",R.drawable.ic_audiolines),
    CONTROLS("Gestures and controls","Hold speed, swipes and shortcuts",R.drawable.ic_slidershorizontal),
    CAPTIONS("Subtitles","Appearance, position and encoding",R.drawable.ic_captions),
    LIBRARY("Library management","Folders, history and storage",R.drawable.ic_folder),
    PREVIEWS("Thumbnails and cache","Frame selection and stored previews",R.drawable.ic_image),
    ADVANCED("Advanced settings","Privacy, accessibility and diagnostics",R.drawable.ic_layers),
    ABOUT("About Riffwren","Version and licenses",R.drawable.ic_info)
}

internal val orientations=listOf("Match video","Follow system","Lock current","Portrait","Landscape")
internal val Ui.orientationMode get()=prefs.getInt("orientationMode",if(flag("autoRotate",true))0 else 2).coerceIn(0,4)
internal val Ui.defaultSpeed get()=PlaybackRules.speedPercent(prefs.getInt("speed",100))
internal val Ui.holdSpeed get()=PlaybackRules.speedPercent(prefs.getInt("holdRate",200),true)
internal fun rateLabel(percent:Int)=(percent/100f).toString().removeSuffix(".0")+"×"

/** Edit in integer percent so repeated taps never accumulate rounding error. */
internal fun Ui.speedPicker(title:String,initial:Int,hold:Boolean=false,choose:(Int)->Unit){
    val min=if(hold)50 else 25
    val max=400
    val step=5
    sheet(title){
        var value=initial
        val readout=label(rateLabel(value),26,strong=true).apply{
            gravity=Gravity.CENTER
            fontFeatureSettings="tnum"
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        lateinit var rail:SeekBar
        lateinit var minus:View
        lateinit var plus:View
        fun select(percent:Int){
            value=percent.coerceIn(min,max)
            readout.text=rateLabel(value)
            rail.progress=(value-min)/step
            rail.stateDescription=readout.text
            minus.isEnabled=value>min
            plus.isEnabled=value<max
            for(button in listOf(minus,plus))button.alpha=if(button.isEnabled)1f else .35f
        }
        minus=glyph(R.drawable.ic_minus,"Slower by 5%"){select(value-step)}
        plus=glyph(R.drawable.ic_plus,"Faster by 5%"){select(value+step)}
        put(row().apply{
            pad(10,0)
            put(minus,dp(48),dp(48))
            put(readout,0,WRAP,1f)
            put(plus,dp(48),dp(48))
        })
        rail=slider((value-min)/step,(max-min)/step){select(min+it*step)}.apply{
            contentDescription=localize(title)
            keyProgressIncrement=1
        }
        put(rail,MATCH,dp(44))
        select(value)
        put(row().apply{
            pad(6,0)
            for(preset in listOf(50,100,150,200)){
                if(childCount>0)put(android.widget.Space(context),dp(6),1)
                put(pill(rateLabel(preset)){select(preset)}.apply{pad(1,5);oneLine()},0,WRAP,1f)
            }
        })
        put(row().apply{
            setPadding(dp(6),dp(6),dp(6),0)
            put(pill("Done",true){dialog?.dismiss();choose(value)},MATCH,WRAP)
        })
    }
}
internal val Ui.skipSeconds get()=prefs.getInt("skipSeconds",10).coerceIn(1,120)
internal val Ui.showClock get()=flag("showClock",flag("status",true))
internal val Ui.showBattery get()=flag("showBattery",flag("status",true))
internal val Ui.hasStatus get()=showClock||showBattery
internal val Ui.newDays get()=prefs.getInt("newDays",2).coerceIn(0,30)
internal val decoderNames=listOf("Auto","HW","HW+","SW")
internal val captionFamilies=listOf("Sans serif","Serif","Monospace","Condensed")
internal val captionColours=listOf("White","Yellow","Mint","Coral")
internal fun Ui.preferenceToggle(name:String,key:String,default:Boolean,after:()->Unit)=Switch(this).apply{
    text=localize(name)
    textSize=16f
    setTextColor(palette.ink)
    pad(14,10);minHeight=dp(55);switchPadding=dp(12)
    val states=arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf())
    thumbTintList=ColorStateList(states,intArrayOf(accent,palette.muted))
    trackTintList=ColorStateList(states,intArrayOf(blend(palette.panel,accent,.38f),
        blend(palette.panel,palette.muted,.23f)))
    isChecked=flag(key,default)
    setOnCheckedChangeListener{_,checked->set(key,checked);after()}
}
