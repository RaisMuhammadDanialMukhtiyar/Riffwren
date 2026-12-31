package dev.zoop.player

import android.graphics.*
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.*
import android.widget.*
import kotlin.math.*

enum class Key(val caption:String,val icon:Int){
    MIN("Minimize",R.drawable.ic_chevrondown),AUDIO("Audio",R.drawable.ic_music2),SUB("Captions",R.drawable.ic_captions),
    QUEUE("Now playing",R.drawable.ic_listvideo),MORE("More",R.drawable.ic_ellipsisvertical),
    DECODER("Decoder",R.drawable.ic_cpu),LEVEL("Volume",R.drawable.ic_volume2),RATE("Speed",R.drawable.ic_gauge),HOLD("Hold speed",R.drawable.ic_chevronsright),
    LOCK("Lock",R.drawable.ic_lockkeyhole),PIP("Picture in picture",R.drawable.ic_pictureinpicture2),PREV("Previous",R.drawable.ic_skipback),
    PLAY("Play",R.drawable.ic_play),NEXT("Next",R.drawable.ic_skipforward),RATIO("Aspect ratio",R.drawable.ic_ratio),ROTATE("Rotate",R.drawable.ic_rotatecw),
    STILL("Save frame",R.drawable.ic_image),LISTEN("Audio only",R.drawable.ic_headphones),REPEAT("Queue & repeat",R.drawable.ic_listordered),
    SLEEP("Sleep timer",R.drawable.ic_timer),SHUFFLE("Shuffle",R.drawable.ic_shuffle),
    EFFECTS("Equalizer & effects",R.drawable.ic_slidersvertical),MIRROR("Mirror",R.drawable.ic_arrowupdown),
    BACKGROUND("Background play",R.drawable.ic_audiolines),MUTE("Mute",R.drawable.ic_volume2),
    MARK("Bookmark",R.drawable.ic_bookmark),INFO("File details",R.drawable.ic_info)
}

class ControlDeck(private val a:MainActivity,private val watch:Watch):FrameLayout(a){
    private var group="portrait"
    private val buttons=linkedMapOf<Key,View>()
    private var bare=false
    // Underlay only the glyph. A bright frame still needs a dark edge, but
    // rendering a blur over the video or shrinking the hit target is unnecessary.
    private fun ImageView.bareIcon(res:Int){
        fun icon(color:Int)=a.getDrawable(res)!!.mutate().apply{setTint(color)}
        val offset=dp(1)
        clearColorFilter()
        setImageDrawable(LayerDrawable(arrayOf(icon(0xC0000000.toInt()),icon(Color.WHITE))).apply{
            setLayerInset(0,0,offset,0,0)
            setLayerInset(1,0,0,0,offset)
        })
    }
    private var lastPlayTap=-1000L
    private var pending=mutableMapOf<String,String>()
    private val undo=ArrayDeque<Map<String,String>>()
    private val time=a.label("00:00",12,Color.WHITE)
    private val end=a.label("00:00",12,Color.WHITE)
    // Use platform seeking, keys and accessibility. Give only the video rail a square profile.
    private val musicRail=MusicRail(a)
    private val seek=object:SeekBar(a){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        init{max=10000;layoutDirection=View.LAYOUT_DIRECTION_LTR}
        override fun onDraw(canvas:Canvas){
            if(watch.now.audio){
                musicRail.draw(canvas,this,progress/max.coerceAtLeast(1).toFloat(),scrubbing||isFocused,watch.full&&watch.isPlaying)
                return
            }
            val left=paddingLeft.toFloat()
            val right=(width-paddingRight).toFloat()
            val x=left+(right-left)*progress/max.coerceAtLeast(1)
            val y=height/2f
            val half=a.dp(4).toFloat()
            val grip=a.dp(if(isPressed||isFocused)3 else 2).toFloat()
            if(bare){
                val dy=half*1.55f
                val inset=dp(2).toFloat()
                paint.color=0x42000000
                canvas.drawRect(left,y-dy,right,y+dy,paint)
                paint.style=Paint.Style.STROKE
                paint.strokeWidth=if(isFocused)inset else 1f
                paint.color=if(isFocused)a.glow else 0xA0FFFFFF.toInt()
                canvas.drawRect(left,y-dy,right,y+dy,paint)
                paint.style=Paint.Style.FILL
                paint.color=a.glow
                if(x>left+inset)canvas.drawRect(left+inset,y-dy+inset,minOf(x,right-inset),y+dy-inset,paint)
                if(scrubbing||isFocused)canvas.drawRect(x-grip,y-dy-inset,x+grip,y+dy+inset,paint)
                return
            }
            paint.color=0x72000000
            canvas.drawRect(left,y-half-1,right,y+half+1,paint)
            paint.color=0x70FFFFFF
            canvas.drawRect(minOf(right,x+grip*2),y-half,right,y+half,paint)
            paint.color=a.glow
            canvas.drawRect(left,y-half,maxOf(left,x-grip*2),y+half,paint)
            canvas.drawRect(x-grip,y-half*2.7f,x+grip,y+half*2.7f,paint)
        }
    }
    private fun clockText()=a.label("",13,Color.WHITE,true).apply{
        oneLine();gravity=Gravity.CENTER;setShadowLayer(5f,0f,1f,Color.BLACK)
        setAutoSizeTextTypeUniformWithConfiguration(9,13,1,android.util.TypedValue.COMPLEX_UNIT_SP)
    }
    private val elapsedText=clockText()
    private val remainingText=clockText()
    private val stamp=a.row().apply{
        gravity=Gravity.CENTER;pad(10,0)
        put(time,WRAP,WRAP)
        put(a.label(" / ",12,a.onPlayerPanel),WRAP,WRAP)
        put(end,WRAP,WRAP)
    }
    private val timeline=seek
    private var scrubbing=false
    private val status=a.label("",12,Color.WHITE,true).apply{gravity=Gravity.CENTER;oneLine()}
    private var lastMinute=-1L
    private val preview=ImageView(a).apply{
        scaleType=ImageView.ScaleType.CENTER_CROP;clipToOutline=true;background=a.surface(14,Color.BLACK)
        visibility=GONE;importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val previewWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
    private var previewTime=0L
    private var previewRunning=false
    private var closing=false
    private fun requestPreview(ms:Long){
        previewTime=ms
        if(closing||previewRunning||watch.now.audio||!scrubbing)return
        val source=watch.now.uri
        previewRunning=true
        previewWorker.execute{
            val frame=runCatching{
                android.media.MediaMetadataRetriever().use{reader->
                    reader.setDataSource(a.applicationContext,android.net.Uri.parse(source))
                    reader.getScaledFrameAtTime(ms*1000,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,360,206)
                }
            }.getOrNull()
            a.runOnUiThread{
                previewRunning=false
                if(!closing&&scrubbing&&watch.now.uri==source){
                    if(frame!=null){preview.setImageBitmap(frame);preview.visibility=VISIBLE}
                    if(previewTime!=ms)requestPreview(previewTime)
                }
            }
        }
    }
    var editing=false
        private set
    var locked=false
        private set
    private var options:View?=null
    private val auto=object:Runnable{
        override fun run(){
            if(watch.now.audio||editing||locked||scrubbing||!watch.isPlaying||!a.flag("hide",true))return
            if(a.dialog!=null)postDelayed(this,1500) else hide()
        }
    }
    private val quick=listOf(Key.RATE,Key.STILL,Key.LISTEN,Key.ROTATE,Key.REPEAT,Key.PIP,
        Key.LEVEL,Key.HOLD,Key.MUTE,Key.SHUFFLE,Key.EFFECTS,Key.SLEEP,Key.BACKGROUND,Key.MIRROR,Key.MARK,Key.INFO)
    private val optional=quick.drop(6).toSet()-setOf(Key.LEVEL,Key.HOLD)
    private fun available(k:Key)=when(k){
        Key.LISTEN->watch.canListenOnly
        Key.EFFECTS->watch.canUseEffects
        Key.BACKGROUND->watch.canBackground
        else->true
    }
    fun quickTools(){
        val orientation=group
        val master="quick.$orientation"
        fun item(key:Key)="control.$orientation.${key.name}.visible"
        a.sheet("Quick tools"){
            put(a.label(if(orientation=="landscape")"Landscape" else "Portrait",13,a.palette.muted).apply{pad(12,5)})
            put(Switch(a).apply{
                text="Show shortcuts";setTextColor(a.palette.ink);isChecked=a.flag(master,true);pad(12,8)
                thumbTintList=ColorStateList.valueOf(a.accent)
                pressFeedback()
                setOnCheckedChangeListener{_,value->a.set(master,value);rebuild()}
            })
            val columns=if(a.resources.configuration.screenWidthDp>365)2 else 1
            for(pair in quick.chunked(columns)){
                val line=a.row()
                for(k in pair){
                    line.put(CheckBox(a).apply{
                        text=a.localize(k.caption);textSize=14f;minHeight=dp(50);setTextColor(a.palette.ink)
                        buttonTintList=ColorStateList.valueOf(a.accent)
                        isChecked=shown(k);isEnabled=available(k)
                        fun highlight(value:Boolean){
                            background=InsetDrawable(if(value)a.frost(15,a.accent) else a.frost(15),dp(3))
                            setTextColor(if(value)a.accent else a.palette.ink)
                        }
                        highlight(isChecked)
                        if(!isEnabled)alpha=.4f else pressFeedback()
                        setOnCheckedChangeListener{_,value->
                            a.set(item(k),value.toString());highlight(value)
                            if(a.moves){
                                scaleX=.94f;scaleY=.94f
                                animate().scaleX(1f).scaleY(1f).setDuration(210)
                                    .setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
                            }
                            rebuild()
                        }
                    },0,WRAP,1f)
                }
                put(line)
            }
            put(a.label("Swipe across the row for more tools. Dimmed items are unavailable in this playback mode.",13,a.palette.muted).apply{pad(12,6)})
            put(a.tile("Reset shortcuts",res=R.drawable.ic_rotatecw){
                val edit=a.prefs.edit().remove(master)
                for(k in quick)edit.remove(item(k)).remove("control.$orientation.${k.name}.point")
                edit.apply();rebuild();quickTools()
            })
        }
    }
    private val always=setOf(Key.MIN,Key.MORE)
    private fun path(k:Key,field:String)="control.$group.${k.name}.$field"
    private fun get(k:Key,field:String)=pending[path(k,field)]?:a.prefs.getString(path(k,field),null)
    private fun shown(k:Key)=k in always || (get(k,"visible")?.toBooleanStrictOrNull()?: (k !in optional))
    private fun point(k:Key)=get(k,"point")?.split(',')?.mapNotNull{it.toFloatOrNull()}?.takeIf{it.size==2}
    private fun dp(v:Int)=a.dp(v)
    private fun remember(){
        undo.addLast(pending.toMap())
        if(undo.size>40)undo.removeFirst()
    }
    private fun save(){
        val edit=a.prefs.edit()
        pending.forEach{(k,v)->if(v.isBlank())edit.remove(k)else edit.putString(k,v)}
        edit.apply()
        finishEdit()
        a.popup("Controls saved")
    }
    private fun finishEdit(){pending.clear();undo.clear();editing=false;rebuild();reveal()}
    fun cancel(){finishEdit()}
    fun begin(){
        if(!editing){editing=true;locked=false;pending.clear();undo.clear()}
        reveal();rebuild()
        a.popup("Drag buttons anywhere. Tap one to hide or restore it.")
    }
    private fun buttonSettings(){
        a.sheet(if(group=="landscape")"Landscape controls" else "Portrait controls"){
            put(a.tile("Save layout",res=R.drawable.ic_check){save()})
            put(a.tile("Cancel changes"){cancel()})
            if(undo.isNotEmpty())put(a.tile("Undo"){pending=undo.removeLast().toMutableMap();rebuild()})
            put(a.tile("Reset this orientation",res=R.drawable.ic_rotatecw){
                remember()
                Key.entries.forEach{k->pending[path(k,"visible")]="";pending[path(k,"point")]=""}
                rebuild()
            })
            Key.entries.filter{it !in always}.forEach{k->
                put(a.tile(k.caption,if(shown(k))"Visible" else "Hidden",k.icon,shown(k)){
                    remember();pending[path(k,"visible")]=(!shown(k)).toString();rebuild();buttonSettings()
                })
            }
        }
    }
    private fun single(k:Key){
        a.sheet(k.caption){
            if(k !in always)put(a.tile("Hide button"){remember();pending[path(k,"visible")]="false";rebuild()})
            put(a.tile("Restore position"){remember();pending[path(k,"point")]="";rebuild()})
            put(a.tile("All buttons"){buttonSettings()})
            put(a.tile("Save layout"){save()})
        }
    }
    // A fade can be interrupted at any alpha. Route taps based on the requested
    // state so a disappearing button can never intercept a fresh reveal.
    private var showing=true
    val controlsVisible get()=showing&&visibility==VISIBLE
    private fun positionCaptions(){
        // Use the actual rail position, including insets and custom placements.
        // A subtitle height set by the viewer takes precedence in CaptionOverlay.
        val limit=if(controlsVisible&&!locked&&!editing&&!watch.now.audio&&seek.parent===this&&seek.top>height/2)
            top+seek.top-dp(4) else Int.MAX_VALUE
        watch.avoidControls(limit)
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        super.onLayout(changed,l,t,r,b)
        positionCaptions()
    }
    override fun onVisibilityChanged(changedView:View,visibility:Int){
        super.onVisibilityChanged(changedView,visibility)
        if(changedView===this&&isAttachedToWindow)positionCaptions()
    }
    override fun dispatchTouchEvent(event:MotionEvent):Boolean{
        if(event.actionMasked==MotionEvent.ACTION_DOWN&&!controlsVisible)return false
        val handled=super.dispatchTouchEvent(event)
        if(handled&&event.actionMasked==MotionEvent.ACTION_DOWN)watch.cancelTap()
        return handled
    }
    fun hideForHold(fromButton:Boolean){
        watch.hideLevels()
        removeCallbacks(auto)
        showing=false
        animate().cancel()
        // Keep the pressed shortcut attached to the touch stream until finger-up.
        if(!fromButton)visibility=INVISIBLE
        else positionCaptions()
        alpha=0f
    }
    fun finishHold(){
        if(!showing&&visibility==VISIBLE)visibility=INVISIBLE
    }
    fun updateHoldButton(){
        val key=buttons[Key.HOLD] as? TextView?:return
        val label=watch.speedText(watch.selectedHoldRate)
        if(key.text!=label){
            key.text=label
            key.contentDescription=a.localize(Key.HOLD.caption)+" · "+label
        }
    }
    fun hide(){
        if(editing||locked||!controlsVisible)return
        showing=false
        removeCallbacks(auto)
        animate().cancel()
        if(!a.moves){alpha=0f;visibility=INVISIBLE;return}
        animate().alpha(0f).setDuration(145).withEndAction{
            if(!showing&&visibility==VISIBLE)visibility=INVISIBLE
        }.start()
    }
    fun reveal(){
        if(closing)return
        val entering=!controlsVisible
        showing=true
        if(entering){
            animate().cancel()
            visibility=VISIBLE
            if(a.moves)animate().alpha(1f).setDuration(120).start() else alpha=1f
        }
        update()
        removeCallbacks(auto)
        if(!watch.now.audio&&!editing&&!locked&&a.flag("hide",true))postDelayed(auto,a.prefs.getInt("hideTicks",9).coerceIn(2,60)*500L)
    }
    fun flip(){if(locked)return;if(controlsVisible)hide()else reveal()}
    fun lock(){locked=!locked;rebuild();reveal()}
    fun stop(){closing=true;previewWorker.shutdownNow();removeCallbacks(auto);removeCallbacks(layoutUpdate);animate().cancel()}
    init{
        clipChildren=false
        seek.contentDescription="Seek"
        seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onStartTrackingTouch(s:SeekBar){scrubbing=true;s.invalidate();removeCallbacks(auto)}
            override fun onProgressChanged(s:SeekBar,v:Int,user:Boolean){
                if(user&&watch.duration>0){val target=watch.duration*v/10000;time.text=LibraryRules.clock(target);elapsedText.text=time.text;if(!watch.now.audio)watch.hud(time.text.toString());requestPreview(target)}
            }
            override fun onStopTrackingTouch(s:SeekBar){
                if(watch.duration>0)watch.seek(watch.duration*s.progress/10000)
                preview.visibility=GONE;preview.setImageDrawable(null);scrubbing=false;s.invalidate();reveal()
            }
        })
    }
    private val layoutUpdate=Runnable{if(!closing)rebuild()}
    fun scheduleLayout(){
        removeCallbacks(layoutUpdate)
        postOnAnimation(layoutUpdate)
    }
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){super.onSizeChanged(w,h,ow,oh);scheduleLayout()}
    fun update(){
        if(!controlsVisible||locked)return
        val minute=System.currentTimeMillis()/60000
        if(lastMinute!=minute&&a.hasStatus){
            lastMinute=minute
            val battery=a.getSystemService(android.os.BatteryManager::class.java)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?:-1
            status.text=listOfNotNull(
                if(a.showClock)android.text.format.DateFormat.getTimeFormat(a).format(java.util.Date()) else null,
                if(a.showBattery&&battery in 0..100)"$battery%" else null
            ).joinToString("   ·   ")
        }
        fun TextView?.updateText(value:String){if(this!=null&&text!=value)text=value}
        if(watch.now.audio){
            lyricsButton?.visibility=if(watch.hasLyrics)VISIBLE else GONE
            musicTitle.updateText(watch.musicTitle);artist.updateText(watch.musicArtist);counter.updateText(watch.queueCount)
            formatText.updateText(watch.musicFormat)
            val liked=a.flag("fav:"+watch.now.uri)
            favorite?.apply{
                if(isSelected!=liked||contentDescription==null){
                    if(liked&&contentDescription!=null)wobble(-12f)
                    isSelected=liked
                    contentDescription=a.localize(if(liked)"Unstar" else "Star")
                    setColorFilter(if(liked)watch.musicColor else Color.WHITE)
                }
            }
            val repeat=watch.musicRepeat
            repeatText.updateText(repeat)
            fun state(key:Key,on:Boolean,description:String=if(on)"On" else "Off"){
                val button=buttons[key] as? ImageView?:return
                if(button.isSelected!=on||button.stateDescription!=description){
                    button.isSelected=on
                    button.stateDescription=description
                    button.setColorFilter(if(on)watch.musicColor else 0xD0FFFFFF.toInt())
                    button.background=if(on)a.round(0x93000000.toInt(),48) else null
                }
            }
            state(Key.SHUFFLE,watch.isShuffled)
            state(Key.REPEAT,repeat.isNotBlank(),when(repeat){"1"->"Repeat one";"All"->"Loop queue";""->"Off";else->repeat})
            state(Key.EFFECTS,a.flag("music.eq"))
            state(Key.SLEEP,watch.sleepActive)
        }
        if(!scrubbing){
            val current=watch.position
            val duration=watch.duration
            val position=LibraryRules.clock(current)
            val total=if(!watch.now.audio&&a.flag("remaining",true))"−"+LibraryRules.clock(duration-current) else LibraryRules.clock(duration)
            if(stamp.parent!=null){time.updateText(position);end.updateText(total)}
            if(elapsedText.parent!=null){elapsedText.updateText(position);remainingText.updateText(total)}
            seek.isEnabled=duration>0
            val next=if(duration>0)(current*10000/duration).toInt().coerceIn(0,10000)else 0
            if(seek.progress!=next)seek.progress=next
        }
        (buttons[Key.PLAY] as? ImageView)?.apply{
            if(tag!=watch.isPlaying){
                if(watch.now.audio)seek.invalidate()
                if(tag!=null)wobble(if(watch.isPlaying)-7f else 7f)
                tag=watch.isPlaying
                val icon=if(watch.isPlaying)R.drawable.ic_pause else R.drawable.ic_play
                if(bare)bareIcon(icon)else setImageResource(icon)
                contentDescription=if(watch.isPlaying)"Pause" else "Play"
            }
        }
        (buttons[Key.RATE] as? TextView).updateText(watch.speedText(watch.rate))
        updateHoldButton()
    }
    private var musicTitle:TextView?=null
    private var lyricsButton:ImageButton?=null
    private var artist:TextView?=null
    private var counter:TextView?=null
    private var favorite:ImageButton?=null
    private var formatText:TextView?=null
    private var repeatText:TextView?=null
    fun songChanged(){
        // Keep the transport and its hit targets fixed through quick successive skips.
        for(label in listOfNotNull(musicTitle,artist)){
            label.animate().cancel()
            if(a.moves&&label.isShown){
                label.alpha=.55f;label.translationY=dp(5).toFloat()
                label.animate().translationY(0f).alpha(1f).setDuration(185)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }else{label.alpha=1f;label.translationY=0f}
        }
    }
    fun musicTint(color:Int){
        if(!watch.now.audio)return
        musicRail.tint=color
        seek.invalidate()
        for(key in listOf(Key.SHUFFLE,Key.REPEAT,Key.EFFECTS,Key.SLEEP)){
            (buttons[key] as? ImageView)?.takeIf{it.isSelected}?.setColorFilter(color)
        }
        favorite?.takeIf{it.isSelected}?.setColorFilter(color)
    }
    private fun musicDeck(w:Int,h:Int){
        val layout=MusicLayout(a,w,h)
        val start=layout.panel
        val available=w-start
        val center=start+available/2
        val unit=layout.unit
        val white=Color.WHITE
        val soft=0xDBFFFFFF.toInt()
        val dark=0xC4090B10.toInt()
        musicRail.tint=watch.musicColor
        fun icon(res:Int,desc:String,cx:Int,cy:Int,size:Int=unit,bg:Int=0,pad:Int=26,action:()->Unit):ImageButton{
            val button=a.glyph(res,desc,white,action).apply{
                val space=size*pad/100
                setPadding(space,space,space,space)
                if(bg!=0)background=RippleDrawable(ColorStateList.valueOf(0x55FFFFFF),a.round(bg,100),null)
            }
            attach(button,cx-size/2,cy-size/2,size,size)
            return button
        }
        val headerWidth=if(layout.wide)start else w
        val top=layout.head/2
        val gap=minOf(dp(12),headerWidth/24)
        icon(R.drawable.ic_chevrondown,"Minimize",unit/2+gap,top){watch.command(Key.MIN)}
        val heading=a.label("NOW PLAYING",11,soft,true).apply{
            gravity=Gravity.CENTER;letterSpacing=.17f;oneLine();includeFontPadding=false
            setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        attach(heading,unit*2+gap,top-unit/2,(headerWidth-2*(unit*2+gap)).coerceAtLeast(1),unit)
        lyricsButton=icon(R.drawable.ic_captions,"Lyrics",headerWidth-3*unit/2-gap,top,pad=29){
            watch.showLyrics()
        }.apply{visibility=if(watch.hasLyrics)VISIBLE else GONE;tooltipText=contentDescription}
        icon(R.drawable.ic_ellipsisvertical,"More",headerWidth-unit/2-gap,top){watch.command(Key.MORE)}
        val side=available/20
        val small=minOf(unit,(layout.room*.15f).toInt()).coerceAtLeast(1)
        val metaY=layout.line(.143f)
        favorite=icon(R.drawable.ic_heart,"Star",start+side+small/2,metaY,small,dark){
            a.toggleFav(watch.now);update()
        }
        icon(R.drawable.ic_volume2,"Volume",w-side-small/2,metaY,small,dark){watch.showMusicVolume()}
        val lineWidth=(available-2*(side+small+gap/2)).coerceAtLeast(1)
        fun chip(value:String,title:Boolean,y:Float,height:Int):TextView{
            val label=a.label(value,if(title)22 else 14,if(title)white else soft,title).apply{
                setSingleLine();includeFontPadding=false;gravity=Gravity.CENTER
                typeface=Typeface.create(Typeface.DEFAULT,if(title)660 else 480,false)
                letterSpacing=if(title)-.025f else 0f
                ellipsize=if(a.moves)android.text.TextUtils.TruncateAt.MARQUEE else android.text.TextUtils.TruncateAt.END
                marqueeRepeatLimit=-1;isSelected=a.moves
                background=a.round(dark,32)
                pad(12,0)
                maxWidth=lineWidth
                setAutoSizeTextTypeUniformWithConfiguration(if(title)14 else 10,if(title)22 else 14,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            }
            val box=FrameLayout(a).apply{addView(label,LayoutParams(WRAP,MATCH,Gravity.CENTER))}
            attach(box,center-lineWidth/2,layout.line(y)-height/2,lineWidth,height)
            return label
        }
        musicTitle=chip(watch.musicTitle,true,.092f,minOf(dp(38),(layout.room*.104f).toInt()))
        artist=chip(watch.musicArtist,false,.191f,minOf(dp(29),(layout.room*.081f).toInt()))
        val row=layout.line(.333f)
        val spread=minOf(available/5,dp(86))
        fun tool(key:Key,res:Int,desc:String,offset:Int)=icon(res,desc,center+spread*offset,row,small){
            watch.command(key)
        }.also{buttons[key]=it}
        tool(Key.EFFECTS,R.drawable.ic_slidersvertical,"Equalizer",-2)
        tool(Key.SLEEP,R.drawable.audio_clock,"Sleep timer",-1)
        tool(Key.REPEAT,R.drawable.audio_repeat,"Repeat & loop",1)
        tool(Key.SHUFFLE,R.drawable.ic_shuffle,"Shuffle",2)
        repeatText=a.label("",9,white,true).apply{
            gravity=Gravity.CENTER;includeFontPadding=false
            importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
            setShadowLayer(2f,0f,1f,Color.BLACK)
        }
        attach(repeatText!!,center+spread-small/2,row+small/5,small,small/3)
        val queue=a.column().apply{
            gravity=Gravity.CENTER
            contentDescription=a.localize("Now playing")
            put(ImageView(a).apply{setImageResource(R.drawable.ic_listordered);setColorFilter(white)},small*2/5,small*2/5)
            counter=a.label(watch.queueCount,11,soft,true).apply{
                oneLine();gravity=Gravity.CENTER;includeFontPadding=false
                setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            }
            put(counter!!,MATCH,small*2/5)
            click{watch.command(Key.QUEUE)}
        }
        attach(queue,center-spread/2,row-small/2,spread,small)
        val cy=layout.line(.552f)
        val size=minOf(dp(94),(available*.248f).toInt(),(layout.room*.242f).toInt()).coerceAtLeast(1)
        val skip=size*69/100
        val offset=(size+skip)/2+gap/2
        val jump=minOf(small,(available-2*offset-skip)/2-gap/2).coerceAtLeast(1)
        val outside=offset+(skip+jump)/2+gap/3
        icon(R.drawable.audio_jump,"Back ${a.skipSeconds} seconds",center-outside,cy,jump,0x99000000.toInt(),25){
            watch.remote("rewind")
        }.rotation=180f
        buttons[Key.PREV]=icon(R.drawable.audio_forward,"Previous",center-offset,cy,skip,Color.BLACK,24){
            watch.command(Key.PREV)
        }.apply{rotation=180f}
        buttons[Key.PLAY]=icon(R.drawable.ic_play,"Play",center,cy,size,Color.BLACK,28){watch.toggle()}
        buttons[Key.NEXT]=icon(R.drawable.audio_forward,"Next",center+offset,cy,skip,Color.BLACK,24){
            watch.command(Key.NEXT)
        }
        icon(R.drawable.audio_jump,"Forward ${a.skipSeconds} seconds",center+outside,cy,jump,0x99000000.toInt(),25){
            watch.remote("forward")
        }
        val timeW=minOf(dp(68),available/5)
        val timeH=minOf(dp(26),layout.room/12)
        val bottom=layout.line(.853f)-timeH/2
        // Keep the full seek gesture separate from the transport and the timestamps.
        val railTop=cy+(size+1)/2
        val railHeight=minOf(dp(48),bottom-railTop).coerceAtLeast(1)
        seek.background=null;seek.thumb=null;seek.pad(8,0)
        attach(seek,start+side-dp(8),(railTop+bottom-railHeight)/2,available-2*side+dp(16),railHeight)
        for((i,text) in listOf(elapsedText,remainingText).withIndex()){
            text.setTextColor(white);text.setShadowLayer(0f,0f,0f,Color.TRANSPARENT)
            text.gravity=Gravity.CENTER;text.background=a.round(dark,18)
            text.setAutoSizeTextTypeUniformWithConfiguration(8,12,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            attach(text,if(i==0)start+side else w-side-timeW,bottom,timeW,timeH)
        }
        formatText=a.label(watch.musicFormat,11,soft).apply{
            gravity=Gravity.CENTER;oneLine();includeFontPadding=false
            setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        attach(formatText!!,start+side,layout.line(.935f)-timeH/2,available-2*side,timeH)
        update()
    }
    private fun attach(v:View,x:Int,y:Int,w:Int,h:Int){
        (v.parent as? ViewGroup)?.removeView(v)
        addView(v,LayoutParams(w,h).apply{leftMargin=x;topMargin=y;gravity=Gravity.LEFT or Gravity.TOP})
    }
    fun rebuild(){
        lastMinute=-1L
        if(width<=0||height<=0)return
        removeAllViews();buttons.clear()
        if(locked||editing||watch.now.audio)watch.hideLevels()
        val w=width;val h=height
        val wide=w>h
        group=if(wide)"landscape" else "portrait"
        background=null
        val style=a.controlStyle
        bare=style==ICONS_ONLY&&!watch.now.audio&&!editing
        for(text in listOf(time,end,status,stamp.getChildAt(1) as TextView)){
            text.setTextColor(if(bare)Color.WHITE else a.onPlayerPanel)
            text.setShadowLayer(if(bare)5f else 0f,0f,1f,Color.BLACK)
        }
        if(locked){
            attach(a.glyph(R.drawable.ic_lockkeyholeopen,"Unlock",Color.WHITE){lock()}.apply{
                if(bare){background=null;bareIcon(R.drawable.ic_lockkeyholeopen)}
                else background=a.round(0x99000000.toInt(),30)
            },dp(8),h-dp(65),dp(50),dp(50));return
        }
        if(watch.now.audio){musicDeck(w,h);return}
        val inset=dp(if(wide)14 else 8)
        val compact=h<dp(315)
        val b=minOf(dp(48),(w-inset*2)/6,h/5).coerceAtLeast(1)
        val center=w/2
        val top=dp(6)+b/2
        val bottom=h-dp(if(wide)10 else 18)-b/2
        val railY=bottom-b/2-dp(if(compact)22 else if(wide)30 else 38)
        val toolsY=railY-dp(if(compact)34 else 48)
        val defaults=mutableMapOf<Key,Rect>()
        fun place(k:Key,x:Int,y:Int,size:Int=b,tall:Int=size){
            if(shown(k))defaults[k]=Rect(x-size/2,y-tall/2,x-size/2+size,y-tall/2+tall)
        }
        place(Key.MIN,inset+b/2,top)
        val topKeys=if(wide)listOf(Key.MORE,Key.QUEUE,Key.SUB,Key.AUDIO) else listOf(Key.SUB,Key.AUDIO,Key.QUEUE)
        topKeys.forEachIndexed{i,k->place(k,w-inset-b/2-b*i,top)}
        if(wide){
            val size=b+dp(8)
            val gap=minOf(dp(91),(w/2-b*5/2-inset).coerceAtLeast(b+dp(5)))
            place(Key.PLAY,center,bottom,size)
            place(Key.PREV,center-gap,bottom,b);place(Key.NEXT,center+gap,bottom,b)
            place(Key.LOCK,inset+b/2,bottom)
            place(Key.RATIO,w-inset-b/2,bottom)
            place(Key.DECODER,w-inset-b*3/2,bottom)
            // Shortcuts are placed below the title, away from the transport controls.
        }else{
            val main=if(compact)b+dp(8) else b+dp(20)
            val gap=minOf(dp(84),(w-b*3-2*inset)/2-dp(3)).coerceAtLeast((main+b)/2+dp(2))
            place(Key.PLAY,center,bottom,main)
            place(Key.PREV,center-gap,bottom,b);place(Key.NEXT,center+gap,bottom,b)
            place(Key.LOCK,inset+b/2,bottom)
            place(Key.RATIO,w-inset-b/2,bottom)
            place(Key.DECODER,w-inset-b*3/2,toolsY)
            place(Key.MORE,w-inset-b/2,toolsY)
        }
        val active=quick.filter{available(it)&&shown(it)&&(editing||a.flag("quick.$group",true))}
        val shortcuts=active.filter{point(it)==null&&!editing}
        val rowY=if(wide)top+b+dp(if(compact)0 else 6) else top+b+dp(30)
        val rowWidth=if(wide&&w>dp(630)&&a.hasStatus)w-inset*2-dp(126) else w-inset*2
        val radius=if(style==1)14 else 48
        val strip=a.row()
        val scroll=HorizontalScrollView(a).apply{
            hideScrollBars();isHorizontalFadingEdgeEnabled=!a.solid;setFadingEdgeLength(dp(9))
            // The shortcuts share one surface. Individually positioned buttons
            // keep their own backgrounds and their existing drag handles.
            if(!bare){
                val panel=a.floatingSurface(radius,true)
                if(style==2&&panel is android.graphics.drawable.GradientDrawable)panel.setStroke(dp(1),a.playerAccent)
                background=InsetDrawable(panel,0,dp(3),0,dp(3))
            }
            setPadding(0,0,0,0)
            addView(strip,FrameLayout.LayoutParams(WRAP,b))
        }
        if(shortcuts.isNotEmpty())attach(scroll,inset,rowY-b/2,minOf(rowWidth,shortcuts.size*(b+dp(4))),b)
        val slots=((w-2*inset)/b).coerceAtLeast(1)
        active.filter{it !in shortcuts}.forEachIndexed{i,k->
            place(k,inset+b/2+i%slots*b,rowY+i/slots*b)
        }
        val positions=mutableMapOf<Key,Rect>()
        defaults.keys.sortedByDescending{point(it)!=null}.forEach{k->
            val rect=defaults.getValue(k)
            point(k)?.let{v->rect.offsetTo(LibraryRules.travels(v[0],w,rect.width()),LibraryRules.travels(v[1],h,rect.height()))}
            if(positions.values.any{Rect.intersects(it,rect)}){
                val x=rect.left;val y=rect.top
                val places=positions.values
                val xs=listOf(x,0,w-rect.width())+places.flatMap{listOf(it.left-rect.width(),it.right)}
                val ys=listOf(y,0,h-rect.height())+places.flatMap{listOf(it.top-rect.height(),it.bottom)}
                var dist=Double.MAX_VALUE
                for(tx in xs.distinct())for(ty in ys.distinct()){
                    if(tx<0||ty<0||tx+rect.width()>w||ty+rect.height()>h)continue
                    val cost=hypot((tx-x).toDouble(),(ty-y).toDouble())
                    if(cost>=dist)continue
                    val test=Rect(tx,ty,tx+rect.width(),ty+rect.height())
                    if(places.any{Rect.intersects(it,test)})continue
                    dist=cost;rect.offsetTo(tx,ty)
                }
            }
            positions[k]=rect
        }
        val left=b+inset+dp(6)
        val titleWidth=w-left-b*topKeys.size-inset-dp(5)
        if(titleWidth>dp(44)&&positions.values.none{Rect.intersects(it,Rect(left,dp(6),left+titleWidth,dp(6)+b))}){
            val title=a.label(watch.now.name,if(wide)16 else 14,Color.WHITE,true).apply{
                oneLine();setShadowLayer(6f,0f,2f,Color.BLACK)
                if(!bare&&(!wide||a.solid||a.liquid)){background=a.floatingSurface(15,true);setTextColor(a.onPlayerPanel);setShadowLayer(0f,0f,0f,0);pad(10,0)}
                measure(MeasureSpec.makeMeasureSpec(titleWidth,MeasureSpec.AT_MOST),MeasureSpec.UNSPECIFIED)
            }
            attach(title,left,top-dp(17),title.measuredWidth.coerceAtMost(titleWidth),dp(34))
        }
        if(!editing){
            seek.progressTintList=ColorStateList.valueOf(a.glow);seek.thumbTintList=seek.progressTintList
            seek.progressBackgroundTintList=ColorStateList.valueOf(0x66FFFFFF)
            val railHeight=dp(if(compact)32 else 48)
            val track=Rect(inset,railY-railHeight/2,w-inset,railY+railHeight/2)
            val obstacles=positions.filterKeys{point(it)!=null}.values
            if(obstacles.any{Rect.intersects(it,track)}){
                val y=(dp(6)+b..h-railHeight).step(dp(3).coerceAtLeast(1)).filter{y->
                    positions.values.none{it.bottom>y&&it.top<y+railHeight}
                }.minByOrNull{abs(it-track.top)}
                if(y!=null)track.offsetTo(inset,y)
            }
            if(wide){
                val side=minOf(dp(62),track.width()/5)
                attach(elapsedText,track.left,track.top,side,track.height())
                attach(remainingText,track.right-side,track.top,side,track.height())
                track.inset(side,0)
            }
            attach(timeline,track.left,track.top,track.width(),track.height())
            stamp.background=if(bare)null else a.floatingSurface(18,true)
            stamp.measure(MeasureSpec.UNSPECIFIED,MeasureSpec.UNSPECIFIED)
            val box=Rect(inset,toolsY-dp(15),inset+minOf(dp(162),maxOf(dp(112),stamp.measuredWidth)),toolsY+dp(15))
            if(!wide&&positions.values.none{Rect.intersects(it,box)}&&!Rect.intersects(track,box))
                attach(stamp,box.left,box.top,box.width(),box.height())
            val statusRect=if(wide)Rect(w-inset-dp(115),top+b-dp(7),w-inset,top+b+dp(19)) else Rect(inset,top+b/2+dp(3),inset+dp(115),top+b/2+dp(29))
            if(a.hasStatus&&(!wide||w>dp(630))&&!compact&&positions.values.none{Rect.intersects(statusRect,it)}){
                status.background=if(bare)null else a.floatingSurface(16,true)
                attach(status,statusRect.left,statusRect.top,statusRect.width(),statusRect.height())
            }
        }
        for(k in shortcuts)positions[k]=Rect(0,0,b,b)
        for((k,r) in positions){
            val text=when(k){Key.HOLD->watch.speedText(watch.selectedHoldRate);Key.RATE->watch.speedText(watch.rate);Key.DECODER->watch.decoderName;else->null}
            val primary=k==Key.PLAY
            val minimal=!a.solid&&!a.liquid&&wide&&!editing&&k in setOf(Key.MIN,Key.AUDIO,Key.QUEUE,Key.SUB,Key.MORE,Key.LOCK,Key.DECODER,Key.RATIO,Key.NEXT,Key.PREV)
            val fg=when{
                bare||minimal->Color.WHITE
                primary&&style<2->Color.BLACK
                primary||k==Key.HOLD->a.playerAccent
                else->a.onPlayerPanel
            }
            val view:View=if(text!=null)a.label(text,if(k==Key.LEVEL||k==Key.DECODER)12 else 13,fg,true).apply{
                gravity=Gravity.CENTER;oneLine()
                setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                pad(4,0)
            }else a.glyph(k.icon,k.caption,fg){}.apply{pad(if(primary)16 else 12)}
            view.contentDescription=a.localize(k.caption)
            val chip=when{
                bare||k in shortcuts->null
                minimal->a.round(0x54000000,radius)
                primary&&style<2->a.round(a.glow,radius)
                else->a.floatingSurface(radius,true)
            }
            if(chip is android.graphics.drawable.GradientDrawable && (editing||style==2))chip.setStroke(dp(1),a.playerAccent)
            val pad=if(primary)dp(2) else if(style==3)dp(6) else dp(4)
            val ripple=if(a.light)0x24000000 else 0x40FFFFFF
            if(bare){
                view.background=null
                if(view is ImageView)view.bareIcon(k.icon)
                if(view is TextView)view.setShadowLayer(5f,0f,1f,Color.BLACK)
            }else view.background=RippleDrawable(ColorStateList.valueOf(ripple),chip?.let{InsetDrawable(it,pad)},InsetDrawable(a.round(Color.WHITE,radius),pad))
            if(view is ImageView)view.pad(if(primary&&wide)12 else if(primary)19 else if(k==Key.NEXT||k==Key.PREV)14 else 13)
            else view.pad(4,0)
            view.click{
                val now=android.os.SystemClock.elapsedRealtime()
                // Two taps on the visible center icon should have the same effect as on the bare video.
                if(k!=Key.PLAY||now-lastPlayTap>=270){
                    if(k==Key.PLAY)lastPlayTap=now
                    reveal();watch.command(k)
                }
            }
            if(editing)enableDragging(k,view)else if(k==Key.HOLD&&view is TextView){
                view.typeface=Typeface.create(Typeface.DEFAULT,750,false)
                view.fontFeatureSettings="tnum"
                view.includeFontPadding=false
                view.pad(0)
                view.contentDescription=a.localize(k.caption)+" · "+view.text
                watch.holdTouch(view)
            }
            buttons[k]=view
            if(k in shortcuts)strip.put(view,b+dp(4),b)else attach(view,r.left,r.top,r.width(),r.height())
        }
        if(editing){
            val strip=a.row().apply{background=a.surface(18,0xEB19191C.toInt());pad(3,2)}
            strip.put(a.glyph(R.drawable.ic_x,"Cancel editing",a.onPlayerPanel){cancel()},dp(43),dp(44))
            strip.put(a.label(if(wide)"Landscape" else "Portrait",13,a.onPlayerPanel,true).apply{gravity=Gravity.CENTER;click{buttonSettings()}},0,WRAP,1f)
            strip.put(a.glyph(R.drawable.ic_slidershorizontal,"Visibility and undo",a.onPlayerPanel){buttonSettings()},dp(44),dp(44))
            strip.put(a.pill("Done",true){save()},WRAP,WRAP)
            val sw=minOf(w-dp(12),dp(300))
            attach(strip,center-sw/2,railY-dp(24),sw,dp(48));options=strip
        }
        if(!editing&&!watch.now.audio){
            val thumbWidth=minOf(w-dp(20),dp(158)).coerceAtLeast(1)
            attach(preview,center-thumbWidth/2,maxOf(inset,railY-dp(165)),thumbWidth,thumbWidth*9/16)
        }
        update()
    }
    private fun enableDragging(key:Key,view:View){
        var sx=0f;var sy=0f;var ox=0f;var oy=0f;var moved=false
        view.click{single(key)}
        view.setOnTouchListener{v,e->
            when(e.actionMasked){
                MotionEvent.ACTION_DOWN->{sx=e.rawX;sy=e.rawY;ox=v.x;oy=v.y;moved=false;v.bringToFront();v.animate().scaleX(1.14f).scaleY(1.14f).setDuration(110).start()}
                MotionEvent.ACTION_MOVE->{
                    if(abs(e.rawX-sx)+abs(e.rawY-sy)>dp(4))moved=true
                    if(moved){v.x=(ox+e.rawX-sx).coerceIn(0f,(width-v.width).coerceAtLeast(0).toFloat());v.y=(oy+e.rawY-sy).coerceIn(0f,(height-v.height).coerceAtLeast(0).toFloat());options?.alpha=.25f}
                }
                MotionEvent.ACTION_UP->{
                    v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
                    if(moved){
                        remember()
                        pending[path(key,"point")]="${LibraryRules.fraction(v.x,width,v.width)},${LibraryRules.fraction(v.y,height,v.height)}"
                        post{rebuild()}
                    }else v.performClick()
                }
                MotionEvent.ACTION_CANCEL->post{rebuild()}
            }
            true
        }
    }
}
