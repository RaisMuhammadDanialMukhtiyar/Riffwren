package dev.zoop.player

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space

internal const val ICONS_ONLY=4
internal val Ui.controlStyle get()=prefs.getInt("shape",0).coerceIn(0,ICONS_ONLY)

/** One selection pattern for themes, control colors and folder artwork. */
private fun Ui.sample(title:String,selected:Boolean,base:Int,ink:Int,tint:Int,
                      preview:View,choose:()->Unit):View{
    val mark=ImageView(this).apply{
        if(selected){
            setImageResource(R.drawable.ic_check)
            setColorFilter(if(Color.luminance(tint)>.35f)Color.BLACK else Color.WHITE)
            background=round(tint,12)
            pad(3)
        }
    }
    val content=column().apply{
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        put(row().apply{
            put(preview,0,WRAP,1f)
            put(mark,dp(20),dp(20))
        })
        put(label(title,14,ink,true).apply{setPadding(0,dp(6),0,0)})
    }
    return column().apply{
        isSelected=selected
        contentDescription=localize(title)
        gravity=Gravity.TOP
        pad(12,10)
        put(content)
        val face=round(base,17).apply{
            setStroke(dp(if(selected)2 else 1),if(selected)tint else blend(base,ink,.17f))
        }
        background=RippleDrawable(ColorStateList.valueOf((ink and 0xffffff) or 0x22000000),face,null)
        click{dialog?.dismiss();choose()}
    }
}

private fun Ui.swatches(vararg colors:Int)=row().apply{
    colors.forEach{color->
        if(childCount>0)put(Space(context),dp(4),1)
        put(View(context).apply{
            background=round(color,12).apply{
                setStroke(1,if(Color.luminance(color)>.5f)0x38000000 else 0x4DFFFFFF)
            }
        },dp(19),dp(19))
    }
}

private fun Ui.grid(target:LinearLayout,cards:List<View>){
    val width=minOf(resources.configuration.screenWidthDp,if(dialog!=null)524 else 900)
    val columns=((width-58)/(134*resources.configuration.fontScale.coerceAtLeast(1f))).toInt().coerceIn(1,4)
    for(group in cards.chunked(columns)){
        target.put(row().apply{
            pad(6,4)
            for((index,card) in group.withIndex()){
                addView(card,LinearLayout.LayoutParams(0,MATCH,1f).apply{
                    if(index>0)marginStart=dp(8)
                })
            }
        })
    }
}

internal fun Ui.section(target:LinearLayout,title:String){
    target.put(label(title,16,strong=true).apply{
        isAccessibilityHeading=true
        setPaddingRelative(dp(10),dp(15),dp(10),dp(5))
    })
}

internal fun MainActivity.themeSamples(target:LinearLayout){
    val families=listOf(
        "Glass" to listOf(10,6,8,9),
        "Pure colors" to (11..18).toList(),
        "Pure color mixes" to (19..palettes.lastIndex).toList(),
        "Classic themes" to listOf(7,0,1,5,2,3,4)
    )
    for((name,indices) in families){
        section(target,name)
        grid(target,indices.map{i->
            val p=paletteFor(i)
            val tint=themeAccent(i)
            sample(palettes[i].name,i==themeIndex,p.bg,p.ink,tint,swatches(p.panel,tint,p.ink)){
                if(i!=themeIndex){
                    set("theme",i)
                    showLibrary()
                    session?.restyle()
                }
            }
        })
    }
}

internal fun MainActivity.chooseFolderColor(shape:FolderStyle){
    sheet("Folder color"){
        put(label("Applies to all video and audio folders",14,palette.muted).apply{pad(10,7)})
        fun choice(option:FolderColor):View{
            val style=LibraryStyle(this@chooseFolderColor,option)
            val preview=row().apply{
                repeat(if(option==FolderColor.VARIETY)3 else 1){index->
                    if(index>0)put(Space(context),dp(3),1)
                    put(FolderArtwork(this@chooseFolderColor,style,shape).apply{bind(index,8,false,0)},dp(29),dp(25))
                }
            }
            return sample(option.title,option==folderColor,palette.bg,palette.ink,accent,preview){
                set("folderColor",option.ordinal)
                showLibrary()
            }
        }
        grid(this,FolderColor.entries.take(2).map(::choice))
        section(this,"Pure colors")
        grid(this,FolderColor.entries.drop(2).map(::choice))
    }
}

internal fun MainActivity.controlSamples(target:LinearLayout){
    val base=shade("11131B")
    section(target,"Button style")
    grid(target,listOf("Icons only","Round","Soft square","Outline","Minimal").mapIndexed{index,name->
        val style=if(index==0)ICONS_ONLY else index-1
        val preview=row().apply{
            for(icon in listOf(R.drawable.ic_play,R.drawable.ic_skipforward)){
                val primary=icon==R.drawable.ic_play
                val filled=primary&&style<2
                put(ImageView(context).apply{
                    if(style!=ICONS_ONLY)background=round(if(filled)glow else shade("30333C"),if(style==1)8 else 16).apply{
                        if(style==2)setStroke(dp(1),glow)
                    }
                    setImageResource(icon)
                    setColorFilter(when{filled->Color.BLACK;primary&&style!=ICONS_ONLY->glow;else->Color.WHITE})
                    pad(if(primary)6 else 7)
                },dp(if(style==3)24 else 28),dp(if(style==3)24 else 28))
                if(primary)put(Space(context),dp(6),1)
            }
        }
        sample(name,controlStyle==style,base,Color.WHITE,glow,preview){
            set("shape",style)
            session?.relayout()
        }
    })
}

internal fun MainActivity.accentSamples(target:LinearLayout,player:Boolean){
    val options=if(!player&&light)lightAccents else accentColors
    val selected=if(player){
        if(flag("systemControls"))-1 else if(prefs.contains("skin"))skinIndex else -2
    }else if(prefs.contains("accent"))accentIndex else -1
    val first=if(player)"Material You" else "Theme default"
    val default=if(player)getColor(android.R.color.system_accent1_200) else themeAccent(themeIndex,false)
    val range=(if(player)-2 else -1)..options.lastIndex
    grid(target,range.map{i->
        val tint=if(i==-2)themeGlow else options.getOrNull(i)?:default
        val base=if(player)shade("11131B") else palette.bg
        val ink=if(player)Color.WHITE else palette.ink
        val preview=if(player)row().apply{
            val bare=controlStyle==ICONS_ONLY
            put(ImageView(context).apply{
                if(!bare)background=round(tint,16)
                setImageResource(R.drawable.ic_play)
                setColorFilter(if(bare)Color.WHITE else Color.BLACK)
                pad(7)
            },dp(28),dp(28))
            put(Space(context),dp(8),1)
            put(View(context).apply{background=round(tint,2)},dp(31),dp(4))
        }else swatches(palette.panel,tint,ink)
        val name=if(i==-2)"Theme default" else accentNames.getOrNull(i)?:first
        sample(name,i==selected,base,ink,tint,preview){
            if(player){
                set("systemControls",i==-1)
                if(i==-2)prefs.edit().remove("skin").apply()
                if(i>=0)set("skin",i)
                session?.relayout()
                renderMini()
            }else{
                if(i==-1)prefs.edit().remove("accent").apply() else set("accent",i)
                showLibrary()
            }
        }
    })
}
