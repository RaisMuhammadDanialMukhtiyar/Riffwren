package dev.zoop.player

import android.app.Activity
import android.content.*
import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.text.*
import android.view.*
import android.widget.*
import android.window.OnBackInvokedDispatcher
import java.io.File
import kotlin.math.roundToInt

class MainActivity:Ui(){
    val exports by lazy{Exports(this)}
    val collections by lazy{CollectionsMenu(this)}
    val videoTools by lazy{VideoTools(this)}
    val logs by lazy{LocalLog(applicationContext)}
    val tools by lazy{LibraryTools(this)}
    private val selected=linkedSetOf<String>()
    private var resumeRequested=false
    private val uiHandler=Handler(Looper.getMainLooper())
    private val changed=Runnable{if(!isDestroyed&&!isFinishing)refresh()}
    private val observer=object:android.database.ContentObserver(uiHandler){
        override fun onChange(self:Boolean){
            if(flag("auto",true)){uiHandler.removeCallbacks(changed);uiHandler.postDelayed(changed,1200)}
        }
    }
    private lateinit var repo:FolderRepository
    val root by lazy{FrameLayout(this)}
    private lateinit var body:LinearLayout
    private var grid:ListView?=null
    private var rowsAdapter:LibraryRows?=null
    private lateinit var header:LinearLayout
    private lateinit var footer:LinearLayout
    private lateinit var libraryStyle:LibraryStyle
    private val folderStyle get()=FolderStyle.entries.getOrNull(prefs.getInt("folderStyle",0))?:FolderStyle.STACKED
    private var itemCount:TextView?=null
    private var previousTab:Int?=null
    private var compact=false
    private fun setCompact(hidden:Boolean){
        if(compact==hidden||finder||selected.isNotEmpty())return
        compact=hidden
        val animate=!flag("reduceMotion")&&android.animation.ValueAnimator.areAnimatorsEnabled()
        fun change(view:View,visible:Boolean,offset:Int){
            view.animate().cancel()
            val alpha=if(visible)1f else 0f
            val y=if(visible)0f else dp(offset).toFloat()
            if(visible)view.visibility=View.VISIBLE
            if(animate){
                view.animate().alpha(alpha).translationY(y).setDuration(170)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .withEndAction{if(!visible)view.visibility=View.INVISIBLE}.start()
            }else{
                view.alpha=alpha;view.translationY=y
                view.visibility=if(visible)View.VISIBLE else View.INVISIBLE
            }
        }
        change(footer,!hidden,24)
    }
    private fun libraryList()=object:ListView(this@MainActivity){
        private var anchor=0f
        private var startX=0f
        override fun dispatchTouchEvent(event:MotionEvent):Boolean{
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{anchor=event.y;startX=event.x}
                MotionEvent.ACTION_MOVE->{
                    val dy=event.y-anchor
                    if(kotlin.math.abs(dy)>dp(12)&&kotlin.math.abs(dy)>kotlin.math.abs(event.x-startX)){
                        if(dy>0)setCompact(false)
                        anchor=event.y;startX=event.x
                    }
                }
            }
            return super.dispatchTouchEvent(event)
        }
        override fun onScrollChanged(l:Int,t:Int,oldL:Int,oldT:Int){
            super.onScrollChanged(l,t,oldL,oldT)
            if(grid!==this)return
            val shifted=canScrollVertically(-1)
            if(compact&&!shifted)setCompact(false)
        }
    }
    private var listBody:View?=null
    private var firstRow:LinearLayout?=null
    private var lastRow:View?=null
    private var displayedColumns=0
    private val updateList=Runnable{if(!isDestroyed&&!isFinishing)renderList()}
    private fun updateClearance(){
        val list=listBody?:return
        val top=header.height+dp(5)
        val bottom=maxOf(footer.height,dp(64))+dp(24)
        if(list is ListView){
            firstRow?.let{if(it.paddingTop!=top)it.setPadding(0,top,0,0)}
            lastRow?.let{if(it.minimumHeight!=bottom)it.minimumHeight=bottom}
        }else if(list.paddingTop!=top||list.paddingBottom!=bottom)list.setPadding(dp(10),top,dp(10),bottom)
    }
    private fun updateColumns(){
        if(grid!=null&&columns()!=displayedColumns){
            uiHandler.removeCallbacks(updateList)
            uiHandler.post(updateList)
        }
    }
    private var mini:MiniPlayer?=null
    private var revealingLibrary=false
    private var catalog=emptyList<Entry>()
    private val pendingDetails=mutableMapOf<String,Entry>()
    private val mergeDetails=Runnable{
        if(pendingDetails.isNotEmpty()){
            val relevant=pendingDetails.values.any{it.audio==audio()&&(folder==null||it.parent==folder)}
            catalog=catalog.map{pendingDetails[it.uri]?:it}
            pendingDetails.clear()
            if(relevant&&!busy)renderList()
        }
    }
    private var errors=emptyList<String>()
    private var busy=false
    private var loaded=false
    private var generation=0
    private var role=0
    private var tab=0
    private var onlyStars=false
    private var musicPage=MusicPage.TRACKS
    private var artist:String?=null
    private fun atLibraryRoot()=tab==0&&folder==null&&artist==null&&!finder&&!onlyStars
    private fun browsingFolders()=atLibraryRoot()&&(!audio()||musicPage==MusicPage.FOLDERS)
    private fun browsingArtists()=audio()&&atLibraryRoot()&&musicPage==MusicPage.ARTISTS
    private fun audioPage(next:MusicPage){
        if(!audio()||!atLibraryRoot()||selected.isNotEmpty()||musicPage==next)return
        val previous=musicPage
        rememberRootPosition()
        musicPage=next
        changeTab(previous.ordinal,next.ordinal)
    }
    private fun resetBrowser(){folder=null;rootPositions.clear();artist=null;finder=false;query="";onlyStars=false;selected.clear()}
    private var folder:String?=null
    private data class LibraryPosition(val key:String?,val row:Int,val top:Int,val atEnd:Boolean)
    // Video folders have no music page. Each audio tab has its own position.
    private val rootPositions=mutableMapOf<MusicPage?,LibraryPosition>()
    private fun rootPage()=musicPage.takeIf{audio()}
    private fun positionKey(e:Entry)=when(rootPage()){
        MusicPage.TRACKS->e.uri
        MusicPage.ARTISTS->e.artistKey
        else->e.parent
    }
    private fun rememberRootPosition(){
        if(!atLibraryRoot())return
        rootPositions.remove(rootPage())
        val list=grid?:return
        if(!list.canScrollVertically(-1))return
        // Use a real media row, even when part of Continue watching is still visible.
        val row=maxOf(list.firstVisiblePosition,list.headerViewsCount)
        val child=list.getChildAt(row-list.firstVisiblePosition)?:return
        rootPositions[rootPage()]=LibraryPosition((list.getItemAtPosition(row) as? Entry)?.let(::positionKey),row,
            child.top-list.paddingTop,!list.canScrollVertically(1))
    }
    private var query=""
    private var finder=false
    private var filesShown=emptyList<Entry>()
    private var lastScan=0L
    private var selectedTree=""
    var session:Watch?=null
    override var dialog:android.app.Dialog?
        get()=super.dialog
        set(value){
            super.dialog=value
            if(window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0)
                value?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if(session?.now?.audio==true){
                session?.hideMusicVolume()
                value?.setOnKeyListener{_,_,event->session?.musicVolumeKey(event)==true}
            }
        }
    private var restoredUri:String?=null
    private var started=false
    private var wallpaper:Bitmap?=null
    private val photo get()=File(filesDir,"backdrop.webp")
    var insets=Rect()
    private var lastWidth=0
    private fun navKey(s:String)="${role}_$s"
    private fun audio()=role==1
    fun thumbnail(view:ImageView,e:Entry)=repo.image(view,e)
    fun knownDuration(e:Entry)=e.lengthMs.takeIf{it>0}?:prefs.getLong("duration:"+e.uri,0L)
    private fun permitted()=repo.grants(role)
    private fun starred(e:Entry)=flag("fav:"+e.uri)
    fun resumeAt(e:Entry)=if(e.audio||flag("incognito"))0L else prefs.getLong("resume:"+e.uri,0)
    fun startedPlaying(e:Entry){
        if(flag("incognito")||collections.privateEntry(e)||!e.audio&&!flag("watchHistory",true))return
        prefs.edit().putString("lastTitle:"+e.uri,e.name).putBoolean("lastAudio:"+e.uri,e.audio)
            .putLong("seen:"+e.uri,System.currentTimeMillis()).apply()
        if(session?.full==false)renderList()
    }
    fun saveTime(e:Entry,value:Long,total:Long){
        if(flag("incognito")||collections.privateEntry(e))return
        val p=if(e.audio||total>0 && value>=total-2400)0L else value.coerceAtLeast(0)
        val edit=prefs.edit().putLong("resume:"+e.uri,p).putLong("duration:"+e.uri,total)
        if(e.audio||flag("watchHistory",true))edit.putString("lastTitle:"+e.uri,e.name)
            .putBoolean("lastAudio:"+e.uri,e.audio).putLong("seen:"+e.uri,System.currentTimeMillis())
        edit.apply()
    }
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        repo=FolderRepository(this,prefs)
        @Suppress("DEPRECATION")
        if(Build.VERSION.SDK_INT<35){
            window.setDecorFitsSystemWindows(false)
            window.statusBarColor=Color.TRANSPARENT
            window.navigationBarColor=Color.TRANSPARENT
        }
        window.isNavigationBarContrastEnforced=false
        window.attributes=window.attributes.apply{
            layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        setContentView(root)
        root.setOnApplyWindowInsetsListener{_,wi->
            val i=wi.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            if(insets==Rect(i.left,i.top,i.right,i.bottom))return@setOnApplyWindowInsetsListener wi
            insets=Rect(i.left,i.top,i.right,i.bottom)
            if(::body.isInitialized){
                body.setPadding(i.left,0,i.right,i.bottom)
                header.setPadding(0,i.top,0,0)
            }
            settingsHost?.setPadding(i.left,i.top,i.right,i.bottom)
            session?.relayout()
            wi
        }
        root.addOnLayoutChangeListener{_,l,_,r,_,_,_,_,_->
            if(lastWidth!=r-l){lastWidth=r-l;updateColumns()}
        }
        role=state?.getInt("role")?:0
        restoredUri=state?.getString("playing")
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT){goBack()}
        if(photo.exists())loadPhoto(null)
        showLibrary()
        runCatching{contentResolver.registerContentObserver(Uri.parse("content://media"),true,observer)}
        installShortcuts()
        state?.getString("settingsPage")?.let{key->PreferencePage.entries.find{it.name==key}?.let{showSettings(it)}}
        if(state==null)handleIncoming(intent)
        if(state==null&&moves&&intent?.action==Intent.ACTION_MAIN&&!resumeRequested){
            splashScreen.setOnExitAnimationListener{screen->
                screen.animate().alpha(0f).setDuration(180).withEndAction{screen.remove()}.start()
                if(session==null&&moves){
                    body.apply{
                        alpha=.32f;scaleX=.967f;scaleY=.967f;translationY=dp(12).toFloat()
                        animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                            .setInterpolator(android.view.animation.DecelerateInterpolator(1.7f)).setDuration(350).start()
                    }
                    footer.apply{
                        translationY=dp(22).toFloat()
                        animate().translationY(0f).setDuration(425)
                            .setInterpolator(android.view.animation.OvershootInterpolator(.78f)).start()
                    }
                }
            }
        }
        refresh()
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent);setIntent(intent);handleIncoming(intent)
        if(resumeRequested&&loaded)resumeLatest()
    }
    private fun handleIncoming(i:Intent?){
        when(i?.action){
            Intent.ACTION_VIEW->i.data?.takeIf{it.scheme in listOf("content","file")}?.let(::direct)
            Intent.ACTION_SEND->i.getParcelableExtra(Intent.EXTRA_STREAM,Uri::class.java)?.takeIf{it.scheme=="content"}?.let(::direct)
            RESUME_ACTION->resumeRequested=true
            AUDIO_ACTION->{musicPage=MusicPage.TRACKS;role=1;tab=0;resetBrowser();showLibrary()}
        }
    }
    private fun resumeLatest(){
        resumeRequested=false
        val last=catalog.filter{!it.audio&&collections.visible(it)&&resumeAt(it)>0}.maxByOrNull{prefs.getLong("seen:"+it.uri,0)}
        if(last!=null)open(last)else popup("No unfinished video available")
    }
    override fun onSaveInstanceState(out:Bundle){
        session?.remember()
        if(settingsHost!=null)out.putString("settingsPage",page.name)
        out.putInt("role",role)
        if(!flag("incognito"))session?.now?.takeUnless(collections::privateEntry)?.let{out.putString("playing",it.uri)}
        super.onSaveInstanceState(out)
    }
    private fun goBack(){
        val player=session
        when{
            settingsHost!=null->settingsBack()
            player!=null&&player.full->player.back()
            selected.isNotEmpty()->clearSelection()
            finder->{finder=false;query="";showLibrary()}
            artist!=null->{artist=null;showLibrary()}
            folder!=null->{folder=null;showLibrary()}
            onlyStars->{onlyStars=false;showLibrary()}
            tab!=0->{tab=0;showLibrary()}
            role!=0->{role=0;showLibrary()}
            else->moveTaskToBack(true)
        }
    }
    override fun onStart(){
        super.onStart()
        repo.foregroundPreviews(true)
        if(started&&flag("auto",true)&&SystemClock.elapsedRealtime()-lastScan>1800)refresh()
        started=true;session?.foreground()
    }
    override fun onWindowFocusChanged(hasFocus:Boolean){
        super.onWindowFocusChanged(hasFocus)
        if(!hasFocus)session?.cancelHold()
    }
    override fun onUserLeaveHint(){
        super.onUserLeaveHint()
        if(settingsHost==null&&dialog?.isShowing!=true&&flag("autoPip"))session?.autoPip()
    }
    override fun onStop(){
        repo.foregroundPreviews(false)
        session?.hideMusicVolume()
        if(session?.queue?.any{collections.privateEntry(it)}==true){dialog?.dismiss();exitPlayer()}
        collections.onStop()
        if(!isInPictureInPictureMode&&session?.isBackgroundActive()!=true)session?.suspendPlayback()
        super.onStop()
    }
    override fun onDestroy(){
        uiHandler.removeCallbacksAndMessages(null);contentResolver.unregisterContentObserver(observer)
        dialog?.dismiss();session?.close();session=null;repo.close();exports.close();collections.close();super.onDestroy()
    }
    override fun onConfigurationChanged(newConfig:Configuration){
        super.onConfigurationChanged(newConfig)
        session?.cancelHold();session?.resetMusicVolume()
        if(themeIndex==6&&lastLight!=light){
            dialog?.dismiss()
            showLibrary();session?.restyle()
        }
        root.post{session?.relayout();updateColumns();if(settingsHost!=null)showSettings(page)}
    }
    override fun onPictureInPictureModeChanged(on:Boolean,config:Configuration){
        super.onPictureInPictureModeChanged(on,config)
        session?.pipChanged(on)
    }
    fun refresh(manual:Boolean=false){
        val token=++generation
        busy=true
        uiHandler.removeCallbacks(mergeDetails)
        mergeDetails.run()
        if(!loaded)renderList()
        val restore:((List<Entry>)->Unit)?=if(loaded)null else {saved->
            runOnUiThread{
                if(!isDestroyed&&!loaded&&generation==token){
                    catalog=saved
                    loaded=true
                    renderList()
                    if(resumeRequested)resumeLatest()
                }
            }
        }
        repo.scan({batch->runOnUiThread{
            if(!isDestroyed&&generation==token){
                for(entry in batch)pendingDetails[entry.uri]=entry
                // Combine fast metadata batches without postponing visible updates indefinitely.
                if(!uiHandler.hasCallbacks(mergeDetails))uiHandler.postDelayed(mergeDetails,500)
            }
        }},initial=restore){data->runOnUiThread{
            if(isDestroyed||generation!=token)return@runOnUiThread
            val repaint=!loaded||catalog!=data.items||errors!=data.skipped||filesShown.isEmpty()
            if(manual){
                val old=catalog.mapTo(hashSetOf()){it.uri}
                val added=data.items.count{it.uri !in old}
                popup("${data.items.size} files · $added new"+if(data.skipped.isNotEmpty())" · Some folders unavailable" else "")
            }
            catalog=data.items;errors=data.skipped;busy=false;loaded=true
            lastScan=SystemClock.elapsedRealtime()
            if(repaint)renderList()
            prepareThumbnails()
            if(resumeRequested)resumeLatest()
            val uri=restoredUri;restoredUri=null
            catalog.firstOrNull{it.uri==uri&&collections.visible(it)}?.let{if(session==null)open(it,false)}
        }}
    }
    private var standaloneVideo:Entry?=null
    fun prepareThumbnails(){
        val entries=if(flag("incognito")||!flag("preload",true))emptyList() else catalog.filter(collections::visible)
        repo.preparePreviews(entries)
        folder?.let{repo.prioritize(it,audio())}
    }
    private fun direct(uri:Uri,videoOnly:Boolean=false){
        Thread{
            val item=runCatching{repo.inspect(uri)}.getOrNull()
            runOnUiThread{
                if(isDestroyed||isFinishing)return@runOnUiThread
                if(item==null||!collections.visible(item)||videoOnly&&item.audio){
                    popup("Could not read this file")
                    return@runOnUiThread
                }
                if(!item.audio&&!flag("incognito")&&flag("watchHistory",true))standaloneVideo=item
                playQueue(listOf(item),0)
            }
        }.start()
    }
    fun pick(code:Int){
        val tree=code==10||code==11||code==30||code==31
        val i=Intent(if(tree)Intent.ACTION_OPEN_DOCUMENT_TREE else Intent.ACTION_OPEN_DOCUMENT)
        if(!tree){
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type=when(code){ 13->"video/*";20->"image/*";22->"audio/*";else->"*/*" }
            if(code==12)i.putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("video/*","audio/*","application/ogg","application/x-matroska"))
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if(tree)i.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        if(code==30||code==31)i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try{startActivityForResult(i,code)}catch(_:ActivityNotFoundException){popup("No document picker available")}
    }
    @Deprecated("Platform document picker callback")
    override fun onActivityResult(code:Int,result:Int,data:Intent?){
        super.onActivityResult(code,result,data)
        if(exports.result(code,result,data)||collections.result(code,result,data)||tools.result(code,result,data))return
        val uri=data?.data?:return
        if(result!=Activity.RESULT_OK||uri.scheme!="content")return
        when(code){
            10,11,30,31->try{
                repo.grant(uri,code%10,code>=30&&data.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION!=0)
                role=code%10;resetBrowser();tab=0
                showLibrary();refresh(true)
            }catch(_:Exception){popup("Could not keep access. Select a readable folder.")}
            12->direct(uri)
            13->direct(uri,videoOnly=true)
            20->loadPhoto(uri)
            21->{
                val owner=session?:return
                val item=owner.now.uri
                Thread{
                    val name=runCatching{repo.inspect(uri).name}.getOrDefault("")
                    val mime=runCatching{contentResolver.getType(uri)}.getOrNull().orEmpty()
                    val type=PlaybackRules.captionType(name,mime)
                    runOnUiThread{
                        if(!isDestroyed&&session===owner&&owner.now.uri==item)owner.attach(uri,true,type)
                    }
                }.start()
            }
            22->session?.attach(uri,false)
        }
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode in 40..41)tools.permissionResult(requestCode-40)
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        val player=session
        if(player?.musicVolumeKey(event)==true)return true
        if(player!=null&&player.full&&dialog==null&&event.action==KeyEvent.ACTION_DOWN){
            when(event.keyCode){
                KeyEvent.KEYCODE_SPACE,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE->player.toggle()
                KeyEvent.KEYCODE_MEDIA_PREVIOUS->player.command(Key.PREV)
                KeyEvent.KEYCODE_MEDIA_NEXT->player.command(Key.NEXT)
                KeyEvent.KEYCODE_J,KeyEvent.KEYCODE_MEDIA_REWIND->player.remote("rewind")
                KeyEvent.KEYCODE_L,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD->player.remote("forward")
                KeyEvent.KEYCODE_C->player.command(Key.SUB)
                KeyEvent.KEYCODE_Q->player.command(Key.QUEUE)
                else->return super.dispatchKeyEvent(event)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    fun chooseSoundtrack(){
        val music=LibraryRules.sort(catalog.filter{it.audio&&collections.visible(it)},0,false)
        if(music.isEmpty()){
            sheet("Soundtrack"){
                put(tile("Choose an audio file",res=R.drawable.ic_music2){pick(22)})
                put(tile("Add an audio folder",res=R.drawable.ic_folderplus){pick(11)})
            }
            return
        }
        val chooser=android.app.AlertDialog.Builder(this)
            .setTitle("Audio folders")
            .setItems(music.map{it.name+"  ·  "+it.folder}.toTypedArray()){_,i->
                session?.attach(Uri.parse(music[i].uri),false)
            }
            .setNeutralButton("Browse…"){_,_->pick(22)}
            .setNegativeButton("Cancel",null)
            .create()
        dialog=chooser
        chooser.setOnDismissListener{if(dialog===chooser)dialog=null}
        chooser.show()
        chooser.listView?.hideScrollBars()
    }
    private fun loadPhoto(uri:Uri?){
        Thread{
            val result=runCatching{
                val source=if(uri==null)ImageDecoder.createSource(photo) else ImageDecoder.createSource(contentResolver,uri)
                val bmp=ImageDecoder.decodeBitmap(source){dec,info,_->
                    val max=maxOf(info.size.width,info.size.height)
                    if(max>1600)dec.setTargetSampleSize((max+1599)/1600)
                    dec.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                }
                bmp
            }.getOrNull()
            runOnUiThread{
                if(!isDestroyed){
                    if(result!=null&&uri!=null)adjustWallpaper(result,true)
                    else if(result!=null){wallpaper=result;showLibrary();session?.applyPhoto()}
                    else if(uri!=null)popup("Could not read this image")
                }
            }
        }.start()
    }
    private fun adjustWallpaper(bitmap:Bitmap,fresh:Boolean){
        frameWallpaper(bitmap,fresh){preview->
            fun applyImage(){
                preview.save()
                wallpaper=bitmap;showLibrary();session?.applyPhoto()
            }
            if(!fresh)applyImage()else Thread{
                val ok=runCatching{
                    val file=android.util.AtomicFile(photo)
                    val out=file.startWrite()
                    try{
                        check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY,90,out))
                        file.finishWrite(out)
                    }catch(e:Exception){file.failWrite(out);throw e}
                }.isSuccess
                runOnUiThread{if(!isDestroyed){if(ok)applyImage()else popup("Could not save image")}}
            }.start()
        }
    }
    fun photoView(player:Boolean):ImageView=Wallpaper(this,wallpaper?.takeIf{
        !solid&&flag(if(player)"wallPlayer" else "wallLibrary",true)
    })
    private var lastLight=false
    private fun changeTab(previous:Int,next:Int){
        showLibrary()
        if(next==previous||flag("reduceMotion")||!android.animation.ValueAnimator.areAnimatorsEnabled())return
        val target=body.findViewById<View>(R.id.mediaKey)?:return
        val direction=if((next>previous) xor (root.layoutDirection==View.LAYOUT_DIRECTION_RTL))1 else -1
        target.translationX=direction*dp(22).toFloat()
        target.alpha=.25f
        target.animate().alpha(1f).translationX(0f).setDuration(195)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }
    fun showLibrary(){
        lastLight=light;updateSystemBars()
        root.layoutDirection=if(prefs.getInt("language",0)==0)View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_RTL
        if(::body.isInitialized)root.removeView(body.parent as View)
        grid=null;rowsAdapter=null;listBody=null;firstRow=null;lastRow=null;compact=false
        val host=object:FrameLayout(this){
            // The library is visible behind a moving audio player but still inactive.
            override fun dispatchTouchEvent(ev:MotionEvent)=session?.full==true||super.dispatchTouchEvent(ev)
        }
        root.addView(host,0,FrameLayout.LayoutParams(MATCH,MATCH))
        libraryStyle=LibraryStyle(this)
        val colors=libraryColors()
        val backing=FrameLayout(this);host.addView(backing,MATCH,MATCH)
        backing.background=if(white&&glass)android.graphics.drawable.ColorDrawable(shade("ECECEC")) else if(glass)backdrop() else android.graphics.drawable.ColorDrawable(colors.header)
        backing.addView(photoView(false),MATCH,MATCH)
        body=column();host.addView(body,MATCH,MATCH)
        body.setPadding(insets.left,0,insets.right,insets.bottom)
        header=column().apply{isClickable=true;setPadding(0,insets.top,0,0)}
        val layers=FrameLayout(this).apply{
            val hasPhoto=wallpaper!=null&&!solid&&flag("wallLibrary",true)
            val base=if(hasPhoto&&!glass)(colors.page and 0xFFFFFF) or 0xB0000000.toInt() else colors.page
            setBackgroundColor(if(white&&glass&&!hasPhoto)shade("ECECEC") else base)
        }
        body.put(layers,MATCH,0,1f)
        val pages=audio()&&atLibraryRoot()
        val content=if(pages)AudioPages(this,musicPage,{selected.isEmpty()},::audioPage) else FrameLayout(this)
        content.id=R.id.mediaKey
        layers.addView(content,MATCH,MATCH)
        footer=object:LinearLayout(this){
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
                val width=minOf(MeasureSpec.getSize(widthMeasureSpec),dp(490))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),heightMeasureSpec)
            }
        }.apply{orientation=LinearLayout.VERTICAL;clipChildren=false;clipToPadding=false}
        itemCount=null
        val bar=row().apply{pad(12,0);minimumHeight=dp(64)}
        if(finder){
            bar.put(navButton(R.drawable.ic_arrowleft,"Back"){goBack()},dp(44),dp(48))
            val field=EditText(this).apply{
                hint=localize(if(audio())"Search audio" else "Search videos");setHintTextColor(palette.muted)
                setTextColor(palette.ink);setSingleLine();setText(query);setSelection(query.length)
                addTextChangedListener(object:TextWatcher{
                    override fun afterTextChanged(s:Editable?){query=s.toString();renderList()}
                    override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
                    override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
                })
            }
            bar.put(field,0,WRAP,1f);field.post{field.requestFocus();field.windowInsetsController?.show(WindowInsets.Type.ime())}
        }else{
            if(artist!=null||folder!=null||onlyStars||tab==3)bar.put(navButton(R.drawable.ic_arrowleft,"Back"){goBack()},dp(42),dp(44))
            if(atLibraryRoot())bar.put(ImageView(this).apply{
                setImageResource(R.drawable.mark)
                contentDescription="Riffwren"
            },dp(36),dp(36))
            val title=when{
                artist!=null->artist!!
                folder!=null->folder!!.substringAfterLast('/').substringAfterLast('\n')
                onlyStars->"Favorites"
                tab==3->"History"
                audio()->"Audio"
                else->"Library"
            }
            val heading=column().apply{
                gravity=Gravity.CENTER_VERTICAL;pad(if(atLibraryRoot())9 else 4,0)
                put(label(title,if(atLibraryRoot())23 else 19,colors.text,true).apply{
                    oneLine();includeFontPadding=false;letterSpacing=-.045f
                    typeface=Typeface.create(Typeface.DEFAULT,550,false)
                })
                if(!atLibraryRoot()){
                    itemCount=label("",11,palette.muted,true).apply{oneLine();visibility=View.GONE;includeFontPadding=false}
                    put(itemCount!!)
                }
                click{setCompact(false);grid?.smoothScrollToPosition(0)}
            }
            bar.put(heading,0,WRAP,1f)
        }
        run{
            lateinit var toolsButton:View
            toolsButton=navButton(R.drawable.library_grid,"Library tools"){showTools(toolsButton)}
            val gear=navButton(R.drawable.library_settings,"Settings"){settings()}
            val search=navButton(R.drawable.ic_search,"Search"){finder=true;showLibrary()}
            for(button in if(finder)listOf(toolsButton,gear) else listOf(search,toolsButton,gear)){
                button.pad(13)
                bar.put(button,dp(48),dp(48))
            }
        }
        header.put(bar)
        selectionTop=row().apply{pad(8,0);minimumHeight=dp(64);visibility=View.GONE}
        header.put(selectionTop)
        if(pages){
            val tabs=row().apply{pad(15,0)}
            MusicPage.entries.forEach{page->
                val name=page.title
                val on=musicPage==page
                tabs.put(column().apply{
                    gravity=Gravity.CENTER_HORIZONTAL
                    isSelected=on
                    put(label(name,15,if(on)colors.highlight else colors.icons,on).apply{
                        gravity=Gravity.CENTER;includeFontPadding=false
                    },MATCH,dp(40))
                    put(View(context).apply{
                        background=round(if(on)colors.highlight else Color.TRANSPARENT,3)
                    },dp(48),dp(3))
                    click{audioPage(page)}
                },0,WRAP,1f)
            }
            header.put(tabs)
        }
        // Extend the header only into the two outer corners, leaving the list free
        // to scroll below the flat toolbar (including on translucent themes).
        val corner=dp(24)
        val fixed=object:FrameLayout(this){
            private val mask=Path()
            override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){
                super.onSizeChanged(w,h,ow,oh)
                val x=w.toFloat()
                val b=h.toFloat()
                val r=corner.toFloat()
                mask.reset()
                mask.moveTo(0f,0f);mask.lineTo(x,0f);mask.lineTo(x,b)
                mask.cubicTo(x,b-r*.5523f,x-r*.4477f,b-r,x-r,b-r)
                mask.lineTo(r,b-r)
                mask.cubicTo(r*.4477f,b-r,0f,b-.5523f*r,0f,b)
                mask.close()
            }
            override fun draw(canvas:Canvas){
                val save=canvas.save()
                canvas.clipPath(mask)
                super.draw(canvas)
                canvas.restoreToCount(save)
            }
            override fun onMeasure(w:Int,h:Int){
                // MATCH_PARENT glass layers must never expand the wrapping header.
                measureChild(header,w,h)
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(header.measuredHeight+corner,MeasureSpec.EXACTLY))
            }
        }.apply{
            setWillNotDraw(false)
            if(!glass)setBackgroundColor(colors.header)
            else{
                addView(GlassStrip(this@MainActivity,content,backing,true),MATCH,MATCH)
                addView(View(context).apply{background=glassSurface(0,colors.header)},MATCH,MATCH)
            }
            addView(header,MATCH,WRAP)
        }
        layers.addView(fixed,FrameLayout.LayoutParams(MATCH,WRAP,Gravity.TOP))
        header.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->updateClearance()}
        mini=MiniPlayer().also{footer.addView(it,LinearLayout.LayoutParams(MATCH,WRAP).apply{
            bottomMargin=dp(8);gravity=Gravity.END
        })}
        navigation=LibraryDock(this,libraryStyle,content,backing,role,previousTab?:role,folder!=null,{next->
            val previous=role
            if(next==previous&&atLibraryRoot()&&(!audio()||musicPage==MusicPage.TRACKS)){
                grid?.smoothScrollToPosition(0)
            }else{
                previousTab=previous
                if(next==1)musicPage=MusicPage.TRACKS
                role=next;resetBrowser();tab=0;changeTab(previous,next)
            }
        },::resumeFromDock)
        previousTab=null
        footer.addView(navigation,LinearLayout.LayoutParams(WRAP,dp(64)).apply{gravity=Gravity.CENTER_HORIZONTAL})
        renderMini()
        selectionFooter=row().apply{
            background=surface(27,palette.panel)
            elevation=dp(7).toFloat()
            visibility=View.GONE
        }
        footer.put(selectionFooter,MATCH,dp(60))
        layers.addView(footer,FrameLayout.LayoutParams(MATCH,WRAP,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply{
            setMargins(dp(8),0,dp(8),dp(9))
        })
        footer.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->updateClearance()}
        renderList()
        if(settingsHost!=null)showSettings(page)
    }
    private fun lastPlayed(entries:Sequence<Entry>):Entry?{
        if(flag("incognito"))return null
        val history=flag("watchHistory",true)
        return entries.filter{(it.audio||history)&&prefs.contains("seen:"+it.uri)&&collections.visible(it)}
            .maxByOrNull{prefs.getLong("seen:"+it.uri,0)}
    }
    private fun dockSession():Watch?{
        val current=session?.takeUnless{it.full}?:return null
        val item=current.now
        val matches=if(folder!=null)item.parent==folder&&item.audio==audio() else !item.audio||audio()
        return current.takeIf{matches&&collections.visible(item)}
    }
    internal fun updateDock(){
        if(!::navigation.isInitialized)return
        val current=dockSession()
        navigation.playback(current?.wantsPlay==true,current?.now?.audio==true)
    }
    private fun resumeFromDock(){
        dockSession()?.let{current->
            if(!current.wantsPlay&&!current.now.audio)current.expand()
            current.toggle()
            updateDock()
            return
        }
        val parent=folder
        fun matches(e:Entry)=if(parent==null)!e.audio else e.parent==parent&&e.audio==audio()
        // Use the canonical parent ID, never the display name shared by unrelated folders.
        val candidates=if(parent==null)catalog.asSequence()+listOfNotNull(standaloneVideo) else catalog.asSequence()
        val latest=lastPlayed(candidates.filter(::matches))
        when{
            latest!=null->open(latest)
            parent==null->pick(13)
            else->filesShown.firstOrNull{matches(it)&&collections.visible(it)}?.let{open(it)}
                ?:popup("No playable files in this folder")
        }
    }
    private fun libraryMore(){
        sheet("More"){
            put(tile("Open a single file",res=R.drawable.ic_fileplay){pick(12)})
            put(tile("Appearance and themes",res=R.drawable.ic_palette){themes()})
            put(tile("Sort and filter",res=R.drawable.ic_slidershorizontal){layoutOptions()})
            put(tile(if(audio())"Audio folders" else "Video folders",res=R.drawable.ic_folder){sources(role)})
            put(tile("Library management",res=R.drawable.ic_librarybig){showSettings(PreferencePage.LIBRARY)})
        }
    }
    private fun showTools(anchor:View){
        val folders=browsingFolders()
        val key=navKey(when{folders->"folderGrid";browsingArtists()->"artistGrid";else->"grid"})
        val gridMode=flag(key,folders||!audio())
        openTools(anchor,gridMode,{grid->set(key,grid);showLibrary()},
            collections={collections.show()},more=::libraryMore,actions=listOf(
            LibraryAction("Refresh",R.drawable.ic_refreshcw){refresh(true)},
            LibraryAction("Add folder",R.drawable.ic_folderplus){pick(10+role)},
            LibraryAction(if(onlyStars)"Show all" else "Favorites",R.drawable.ic_star,onlyStars){
                val filter=!onlyStars;tab=0;resetBrowser();onlyStars=filter;showLibrary()
            },
            LibraryAction("Sort and filter",R.drawable.ic_slidershorizontal){layoutOptions()}
        ))
    }
    private fun columns():Int{
        if(browsingArtists())return if(flag(navKey("artistGrid")))2 else 1
        if(browsingFolders()){
            if(!flag(navKey("folderGrid"),true))return 1
            val available=if(root.width>0)(root.width-insets.left-insets.right)/resources.displayMetrics.density
                else resources.configuration.screenWidthDp.toFloat()
            return (available/132f).roundToInt().coerceIn(3,10)
        }
        if(!flag(navKey("grid"),!audio()))return 1
        val width=if(root.width>0)root.width/resources.displayMetrics.density else resources.configuration.screenWidthDp.toFloat()
        return (width/listOf(116,179,280)[prefs.getInt(navKey("size"),1)]).roundToInt().coerceIn(1,8)
    }
    private fun renderList(){
        if(!::body.isInitialized||session?.full==true)return
        uiHandler.removeCallbacks(updateList)
        val holder=body.findViewById<FrameLayout>(R.id.mediaKey)?:return
        val prior=if(grid?.isAttachedToWindow==true)grid?.firstVisiblePosition?:0 else 0
        val scrollY=grid?.takeIf{it.isAttachedToWindow}?.getChildAt(0)?.top
        val folders=browsingFolders()
        val artists=browsingArtists()
        val columnCount=columns()
        val quality=if(audio())0 else prefs.getInt(navKey("quality"),0)
        val length=prefs.getInt(navKey("length"),0)
        var source=catalog.filter{it.audio==audio() && (folder==null||folder==it.parent)&&
            (artist==null||it.artistName.equals(artist,true))&&collections.visible(it)&&
            LibraryRules.matches(it.pixels,if(length==0)0L else knownDuration(it),quality,length)}
        if(query.isNotBlank())source=source.filter{it.name.contains(query,true)||it.folder.contains(query,true)||it.audio&&it.artistName.contains(query,true)}
        if(onlyStars)source=source.filter(::starred)
        val items=if(folders)source else if(tab==3)source.filter{prefs.contains("seen:"+it.uri)}.sortedByDescending{prefs.getLong("seen:"+it.uri,0)}
            else LibraryRules.sort(source,prefs.getInt(navKey("sort"),1),flag(navKey("reverse")),::knownDuration){prefs.getLong("seen:"+it.uri,0)}
        filesShown=items
        if(selected.isNotEmpty()||selectionTop.visibility==View.VISIBLE){
            selected.retainAll(items.mapTo(hashSetOf()){it.uri})
            updateSelection(false)
        }
        val grouped=when{
            folders->items.groupBy{it.parent}
            artists->items.groupBy{it.artistKey}
            else->emptyMap()
        }
        val entries=when{
            folders->grouped.values.map{it.first()}.sortedBy{it.folder.lowercase()}
            artists->grouped.values.map{it.first()}.sortedWith(compareBy({it.artist.isNullOrBlank()},{it.artistKey}))
            else->items
        }
        itemCount?.apply{
            visibility=if(entries.isEmpty())View.GONE else View.VISIBLE
            text=if(errors.isNotEmpty())"Folder unavailable" else "${entries.size} "+when{
                artists->if(entries.size==1)"artist" else "artists"
                folders->if(entries.size==1)"folder" else "folders"
                audio()->if(entries.size==1)"track" else "tracks"
                else->if(entries.size==1)"video" else "videos"
            }
        }
        val reuse=entries.isNotEmpty()&&rowsAdapter!=null&&columnCount==displayedColumns
        if(!reuse){
            holder.removeAllViews()
            grid=null;rowsAdapter=null;firstRow=null;lastRow=null
        }
        val c=firstRow?:column()
        if(tab==3&&!reuse){
            val history=row().apply{pad(14,1)}
            history.put(label(if(audio())"Audio history" else "Video history",19,strong=true),0,WRAP,1f)
            history.put(pill("Manage"){tools.history(audio())},WRAP)
            c.put(history)
        }
        if(entries.isEmpty()){
            setCompact(false);grid=null;c.gravity=Gravity.CENTER;c.pad(22,12)
            if(busy){c.put(ProgressBar(this),dp(40),dp(40))}
            val missing=permitted().isEmpty()&&!flag("device$role")
            val title=when{busy->"Checking your folders";query.isNotEmpty()||quality+length>0->"No matches";onlyStars->"No favorites yet";tab==3->"No history yet";missing->if(audio())"Add your music" else "Your videos";else->"No playable files found"}
            val subtitle=when{busy->"";errors.isNotEmpty()->"Some locations are unavailable. Reconnect them in Settings.";onlyStars->"Long-press a file, select more if you like, then tap the star at the top.";tab==3->"Played files appear here.";quality+length>0->"Try clearing the duration or resolution filter.";else->"Choose a folder so Riffwren can find and play your files. You can change access in Settings."}
            val empty=column().apply{
                gravity=Gravity.CENTER;pad(16,24)
                if(glass)background=frost(30)
                put(ImageView(this@MainActivity).apply{
                    setImageResource(when{tab==3->R.drawable.ic_history;onlyStars->R.drawable.ic_star;audio()->R.drawable.ic_music2;else->R.drawable.mark})
                    if((onlyStars||tab==3)||audio())setColorFilter(accent)
                    if(glass){background=frost(25);pad(13)}
                },dp(72),dp(72))
                put(label(title,23,strong=true).apply{gravity=Gravity.CENTER;pad(0,6)})
                if(!busy){
                    put(label(subtitle,14,palette.muted).apply{gravity=Gravity.CENTER;pad(12,13)})
                    if(quality+length>0)put(pill("Clear filters",true){set(navKey("quality"),0);set(navKey("length"),0);renderList()},WRAP)
                    else if((onlyStars||tab==3))put(pill("Browse library",true){tab=0;resetBrowser();showLibrary()},WRAP)
                    else put(pill(if(audio())"Add audio folder" else "Add video folder",true){pick(10+role)},WRAP)
                    put(label("Open a single file",15,accent,true).apply{pad(10,15);click{pick(12)}},WRAP)
                }
            }
            c.put(empty)
            val scroll=ScrollView(this).apply{hideScrollBars();isFillViewport=true;clipToPadding=false;addView(c)}
            holder.addView(scroll,MATCH,MATCH);listBody=scroll;updateClearance();return
        }
        if(atLibraryRoot()&&!artists){
            val colors=libraryColors()
            val songs=audio()&&!folders
            val recent=if(!flag("showRecent",true)||flag("incognito")||!songs&&(audio()||!flag("watchHistory",true)))emptyList()
                else items.asSequence().filter{if(songs)prefs.contains("seen:"+it.uri) else resumeAt(it)>3000}
                    .sortedByDescending{prefs.getLong("seen:"+it.uri,0)}.take(if(songs)1 else 8).toList()
            val signature=listOf(recent.map{Triple(it,resumeAt(it),knownDuration(it))},body.width,
                flag(navKey("thumb"),true),prefs.getInt("previewMode",0),prefs.getInt("previewEpoch",0))
            if(c.tag!=signature){
                c.tag=signature
                c.removeAllViews()
                buildRecent(c,recent,folders,songs,colors)
            }
        }
        val latest=if(!flag("markLast",true))null else if(folder!=null)
            lastPlayed(catalog.asSequence().filter{it.parent==folder&&it.audio==audio()})
            else lastPlayed(items.asSequence())
        // Keep the ListView and its attached images alive across metadata changes,
        // favorite toggles, background playback and a return from full screen.
        if(reuse){
            rowsAdapter!!.submit(entries,grouped,latest)
            return
        }
        val g=libraryList()
        displayedColumns=columnCount
        grid=g
        g.hideScrollBars()
        val rows=LibraryRows(columnCount,folders,artists)
        rowsAdapter=rows
        g.setPadding(dp(rows.edge),0,dp(rows.edge),0)
        g.divider=null
        g.dividerHeight=if(rows.folderGrid)0 else dp(8)
        firstRow=c
        c.setPadding(0,header.height+dp(5),0,0)
        g.addHeaderView(c,null,false)
        lastRow=View(this).also{g.addFooterView(it,null,false)}
        rows.submit(entries,grouped,latest)
        g.adapter=rows
        holder.addView(g,MATCH,MATCH)
        listBody=g;updateClearance()
        val saved=if(atLibraryRoot())rootPositions.remove(rootPage())else null
        if(saved!=null){
            // A scan or rotation may have changed the order or number of columns.
            val index=entries.indexOfFirst{positionKey(it)==saved.key}
            val last=g.headerViewsCount+rows.count-1
            val row=if(index>=0)g.headerViewsCount+index/columnCount else saved.row.coerceAtMost(last)
            if(saved.atEnd)g.setSelectionFromTop(last,0)
            else g.setSelectionFromTop(row,saved.top)
        }else if(prior in 0 until g.count&&scrollY!=null)g.setSelectionFromTop(prior,scrollY-g.paddingTop)
    }
    private fun buildRecent(c:LinearLayout,recent:List<Entry>,folders:Boolean,songs:Boolean,colors:LibraryColors){
        val featured=recent.firstOrNull()
        if(featured!=null){
            val heading=row().apply{pad(8,0)}
            val headingText=if(songs)"Recently played" else "Continue watching"
            heading.put(label(headingText,17,colors.text,true).apply{oneLine();letterSpacing=-.024f},0,WRAP,1f)
            heading.put(label("See all",14,colors.highlight,true).apply{
                gravity=Gravity.CENTER;click{tab=3;resetBrowser();showLibrary()}
            },dp(64),dp(44))
            c.put(heading)
            val strip=row()
            val width=body.width.takeIf{it>0}?:resources.displayMetrics.widthPixels
            val available=width-insets.left-insets.right
            val largeType=resources.configuration.fontScale>1.25f
            val cardWidth=(available*(if(largeType).81f else .71f)).roundToInt()
                .coerceIn(dp(230),dp(if(largeType)330 else 286)).coerceAtMost((available-dp(34)).coerceAtLeast(1))
            val high=dp(when{
                songs->if(largeType)104 else 82
                largeType->78
                else->64
            })
            for(last in recent){
                val watched=resumeAt(last)
                val total=knownDuration(last)
                val card=row().apply{
                    background=glassSurface(if(songs)21 else 19,colors.folder)
                    gravity=Gravity.CENTER_VERTICAL
                    if(songs)pad(8,7) else pad(6,6)
                    click{open(last)}
                }
                val cover=FrameLayout(this).apply{
                    background=round(colors.selection,if(songs)15 else 13);clipToOutline=true
                    addView(ImageView(context).apply{
                        setImageResource(if(songs)R.drawable.ic_music2 else R.drawable.ic_film)
                        setColorFilter(colors.icons)
                    },FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER))
                    if(flag(navKey("thumb"),true))addView(ImageView(context).apply{scaleType=ImageView.ScaleType.CENTER_CROP;repo.image(this,last,true)},MATCH,MATCH)
                    if(total>watched&&watched>0){
                        addView(ProgressBar(context,null,android.R.attr.progressBarStyleHorizontal).apply{
                            max=1000;progress=(watched*1000/total).toInt()
                            progressBackgroundTintList=android.content.res.ColorStateList.valueOf(0x48000000)
                            progressTintList=android.content.res.ColorStateList.valueOf(colors.highlight)
                        },FrameLayout.LayoutParams(MATCH,dp(3),Gravity.BOTTOM).apply{
                            setMargins(dp(8),0,dp(8),dp(4))
                        })
                    }
                }
                card.put(cover,dp(if(songs)66 else if(cardWidth<dp(250))68 else 80),MATCH)
                val episode=Regex("(?i)\\bS[0-9]{1,2}E[0-9]{1,3}\\b").find(last.title).takeUnless{songs}
                val title=episode?.let{last.title.substring(0,it.range.first).trimEnd(' ','.','-').ifEmpty{last.title}}?:last.title
                val desc=when{
                    watched>0&&total>watched->LibraryRules.clock(total-watched)+" left"
                    total>0->LibraryRules.clock(total)
                    else->last.folder
                }
                card.put(column().apply{
                    setPaddingRelative(dp(if(songs)10 else 8),0,dp(if(songs)10 else 3),0)
                    put(label(title,if(songs)14 else 13,colors.text,true).apply{
                        maxLines=if(songs)2 else 1;ellipsize=TextUtils.TruncateAt.END;includeFontPadding=false
                    })
                    put(label(listOfNotNull(episode?.value,desc).joinToString(" · "),12,colors.icons).apply{
                        oneLine();includeFontPadding=false;setPadding(0,dp(3),0,0)
                    })
                },0,WRAP,1f)
                card.put(glyph(R.drawable.ic_play,"Play",colors.text){
                    open(last)
                }.apply{
                    background=android.graphics.drawable.InsetDrawable(glassSurface(24,colors.selection),dp(if(songs)3 else 7))
                    pad(if(songs)14 else 16)
                },dp(if(songs)45 else 48),dp(if(songs)45 else 48))
                strip.addView(card,LinearLayout.LayoutParams(cardWidth,high).apply{marginEnd=dp(10)})
            }
            // Horizontal paging is reserved for the audio library tabs.
            if(songs){
                strip.getChildAt(0).layoutParams=LinearLayout.LayoutParams(MATCH,high)
                strip.pad(8,0)
                c.put(strip)
            }else c.put(HorizontalScrollView(this).apply{
                hideScrollBars();pad(8,0);clipToPadding=false;addView(strip)
            },MATCH,WRAP)
        }
        if(!folders||featured!=null&&!audio())c.put(label(if(folders)"Folders" else "All tracks",17,colors.text,true).apply{
            letterSpacing=-.025f;setPadding(dp(9),dp(if(featured!=null)15 else 3),dp(9),dp(9))
        })
    }
    private inner class LibraryRows(val columnCount:Int,val folders:Boolean,val artists:Boolean):BaseAdapter(){
        val folderGrid=folders&&columnCount>1
        val edge=if(folderGrid)0 else 10
        private val gap=edge
        private val colors=libraryColors()
        private var entries=emptyList<Entry>()
        private var grouped=emptyMap<String,List<Entry>>()
        private var latest:Entry?=null
        fun submit(entries:List<Entry>,grouped:Map<String,List<Entry>>,latest:Entry?){
            this.entries=entries
            this.grouped=grouped
            this.latest=latest
            notifyDataSetChanged()
        }
        override fun getCount()=(entries.size+columnCount-1)/columnCount
        override fun getItem(i:Int)=entries[i*columnCount]
        override fun getItemId(i:Int)=i.toLong()
        override fun areAllItemsEnabled()=true
        override fun getView(i:Int,old:View?,parent:ViewGroup):View{
            val strip=old as? LinearLayout?:row().apply{
                gravity=if(folderGrid)Gravity.CENTER_VERTICAL else Gravity.TOP
                repeat(columnCount){j->addView(when{folders->FolderTile(folderGrid,colors);artists->ArtistTile(columnCount>1,colors);else->LibraryTile()},LinearLayout.LayoutParams(0,WRAP,1f).apply{if(j>0)marginStart=dp(gap)})}
            }
            val width=((parent.width.takeIf{it>0}?:resources.displayMetrics.widthPixels)-dp(edge*2+(columnCount-1)*gap))/columnCount
            for(j in 0 until columnCount){
                val tile=strip.getChildAt(j)
                val e=entries.getOrNull(i*columnCount+j)
                tile.visibility=if(e==null)View.INVISIBLE else View.VISIBLE
                if(e!=null)when(tile){
                    is ArtistTile->tile.bind(e,grouped.getValue(e.artistKey))
                    is FolderTile->tile.bind(e,grouped.getValue(e.parent),e.parent==latest?.parent,i*columnCount+j)
                    is LibraryTile->tile.bind(e,width,e.uri==latest?.uri)
                }
            }
            return strip
        }
    }
    private fun openedKey(e:Entry)="opened:"+e.audio+":"+e.parent
    private fun unseen(e:Entry,after:Long=0L)=newDays>0&&e.discoveredAt>maxOf(after,System.currentTimeMillis()-newDays*86400000L)&&
        prefs.getLong("seen:"+e.uri,0L)<e.discoveredAt

    private inner class FolderTile(val tiled:Boolean,val colors:LibraryColors):LinearLayout(this@MainActivity){
        private val artwork=FolderArtwork(this@MainActivity,libraryStyle,folderStyle)
        private val title=label("",if(tiled)14 else 17,colors.text,true).apply{
            maxLines=2;ellipsize=TextUtils.TruncateAt.END;includeFontPadding=false
            if(tiled){
                gravity=Gravity.START;letterSpacing=-.012f
                typeface=Typeface.create(Typeface.DEFAULT,600,false)
                setPadding(0,dp(8),0,0)
            }
        }
        private val location=if(tiled)null else label("",13,palette.muted).apply{
            oneLine();ellipsize=TextUtils.TruncateAt.MIDDLE;pad(0,2)
        }
        private val details=if(tiled)null else label("",12,palette.muted).apply{oneLine()}
        private val play=View(context).apply{
            foreground=android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x40FFFFFF),null,round(Color.WHITE,24))
            setOnLongClickListener{this@FolderTile.performLongClick()}
        }
        init{
            orientation=if(tiled)VERTICAL else HORIZONTAL
            gravity=if(tiled)Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
            if(tiled)pad(7,11) else pad(10,7)
            val art=object:FrameLayout(context){
                override fun onMeasure(w:Int,h:Int){
                    val width=MeasureSpec.getSize(w)
                    super.onMeasure(w,MeasureSpec.makeMeasureSpec((width*157f/183).roundToInt(),MeasureSpec.EXACTLY))
                }
            }
            art.addView(artwork,MATCH,MATCH)
            art.addView(play,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.TOP or Gravity.LEFT).apply{
                topMargin=dp(if(tiled)8 else 0)
            })
            put(art,if(tiled)MATCH else dp(70),WRAP)
            if(tiled)put(title)
            else put(column().apply{pad(14,5);put(title);put(checkNotNull(location));put(checkNotNull(details))},0,WRAP,1f)
        }
        fun bind(e:Entry,items:List<Entry>,recent:Boolean,index:Int){
            title.text=e.folder
            title.setTextColor(if(recent)colors.highlight else colors.text)
            val opened=prefs.getLong(openedKey(e),0L)
            val added=if(flag("incognito"))0 else items.count{unseen(it,opened)}
            artwork.bind(index,items.size,e.audio,added)
            location?.text=e.parent.substringAfter('\n').substringBeforeLast('/',"").ifBlank{
                if(e.source=="MediaStore")"Device storage" else "Selected folder"
            }
            if(details!=null){
                val lengths=items.map{knownDuration(it)}
                val total=lengths.sum()
                val clock=LibraryRules.clock(total)
                val suffix=if(total in 3600000L until 36000000L)"0$clock" else clock
                details.text=artwork.contentDescription.toString()+if(lengths.all{it>0})"  ·  $suffix" else ""
            }
            play.contentDescription=localize("Play")+" "+e.folder
            play.click{
                val first=lastPlayed(items.asSequence())?:LibraryRules.sort(items,0,false).first()
                open(first)
            }
            click{
                if(added>0&&!flag("incognito"))prefs.edit().putLong(openedKey(e),System.currentTimeMillis()).apply()
                rememberRootPosition()
                repo.prioritize(e.parent,e.audio)
                folder=e.parent;finder=false;query="";changeTab(0,1)
            }
            setOnLongClickListener{collections.actions(e,true);true}
        }
    }
    private inner class ArtistTile(tiled:Boolean,colors:LibraryColors):LinearLayout(this@MainActivity){
        private val cover=ImageView(context).apply{scaleType=ImageView.ScaleType.CENTER_CROP}
        private val name=label("",16,colors.text,true).apply{oneLine()}
        private val count=label("",13,colors.icons).apply{oneLine();pad(0,2)}
        private val play=glyph(R.drawable.ic_play,"Play",colors.text){}.apply{
            background=android.graphics.drawable.InsetDrawable(round(colors.selection,24),dp(3));pad(14)
        }
        init{
            orientation=if(tiled)VERTICAL else HORIZONTAL
            gravity=Gravity.CENTER
            background=glassSurface(22,colors.folder)
            pad(12,10)
            val side=dp(if(tiled)88 else 56)
            put(FrameLayout(context).apply{
                background=round(colors.selection,64);clipToOutline=true
                addView(ImageView(context).apply{setImageResource(R.drawable.ic_music2);setColorFilter(colors.icons)},
                    FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER))
                addView(cover,MATCH,MATCH)
            },side,side)
            val info=column().apply{
                pad(if(tiled)0 else 12,5)
                if(tiled){name.gravity=Gravity.CENTER;count.gravity=Gravity.CENTER}
                put(name);put(count)
            }
            if(tiled)put(info) else put(info,0,WRAP,1f)
            put(play,dp(46),dp(46))
        }
        fun bind(entry:Entry,tracks:List<Entry>){
            name.text=localize(entry.artistName)
            count.text=if(tracks.size==1)"1 track" else "${tracks.size} tracks"
            if(flag(navKey("thumb"),true))repo.image(cover,entry,true) else repo.clearImage(cover)
            play.contentDescription=localize("Play")+" "+name.text
            play.click{playQueue(tracks,0)}
            click{rememberRootPosition();artist=entry.artistName;changeTab(0,1)}
        }
    }
    private inner class LibraryTile:LinearLayout(this@MainActivity){
        private var uri=""
        private var recent=false
        private val check=ImageView(context).apply{
            background=round(accent,14);setImageResource(R.drawable.ic_check)
            setColorFilter(palette.bg);pad(3);elevation=dp(2).toFloat()
        }
        private val tint=View(context).apply{setBackgroundColor((accent and 0xffffff) or 0x48000000)}
        private val badge=label("",11,Color.WHITE,true).apply{
            background=round(shade("F33C58"),4)
            includeFontPadding=false;gravity=Gravity.CENTER;pad(6,2);letterSpacing=.035f
        }
        private var expiry=0L
        private val expire=Runnable{badge.text="";badge.visibility=GONE}
        override fun onDetachedFromWindow(){
            selectionMotion?.cancel()
            badge.removeCallbacks(expire);super.onDetachedFromWindow()
        }
        override fun onAttachedToWindow(){
            super.onAttachedToWindow()
            if(badge.visibility==VISIBLE)badge.postDelayed(expire,(expiry-System.currentTimeMillis()).coerceAtLeast(0))
        }
        val gridMode=flag(navKey("grid"),!audio())
        private val radius=if(gridMode)19 else 23
        private val selection=round(blend(palette.panel,accent,.14f),radius).apply{setStroke(dp(1),accent);alpha=0}
        private var selectionMotion:android.animation.ValueAnimator?=null
        val image=ImageView(context)
        private val circular=audio()&&!gridMode
        private val previewRadius=if(circular)40 else 13
        val preview=object:FrameLayout(context){
            // The Android outline is hardware-only. Also clip covers on software canvases.
            private val mask=Path()
            override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
                super.onSizeChanged(w,h,oldw,oldh)
                val r=dp(previewRadius).toFloat()
                mask.rewind();mask.addRoundRect(0f,0f,w.toFloat(),h.toFloat(),r,r,Path.Direction.CW)
            }
            override fun dispatchDraw(canvas:Canvas){
                if(canvas.isHardwareAccelerated){super.dispatchDraw(canvas);return}
                val save=canvas.save()
                canvas.clipPath(mask);super.dispatchDraw(canvas);canvas.restoreToCount(save)
            }
        }
        val name=label("",15,strong=true)
        val detail=label("",12,palette.muted)
        val extra=glyph(if(gridMode)R.drawable.ic_ellipsisvertical else R.drawable.library_more,"File actions",palette.muted){}
        val playTrack=if(!gridMode&&audio())glyph(R.drawable.ic_play,"Play",palette.ink){}.apply{
            background=android.graphics.drawable.InsetDrawable(round(if(light)Color.WHITE else palette.bg,24),dp(3))
            pad(13)
        }else null
        init{
            orientation=if(gridMode)VERTICAL else HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            // Keep the six-dp frame in every state. The inner and outer arcs share a center.
            setWillNotDraw(false)
            if(gridMode)pad(6) else pad(12,10)
            preview.background=round(palette.panel,previewRadius);preview.clipToOutline=true
            preview.addView(ImageView(context).apply{setImageResource(if(audio())R.drawable.ic_music2 else R.drawable.ic_film);setColorFilter(palette.muted)},FrameLayout.LayoutParams(dp(27),dp(27),Gravity.CENTER))
            image.scaleType=ImageView.ScaleType.CENTER_CROP;preview.addView(image,MATCH,MATCH)
            preview.addView(tint,MATCH,MATCH)
            preview.addView(badge,FrameLayout.LayoutParams(WRAP,WRAP,Gravity.TOP or Gravity.START).apply{
                topMargin=dp(6);marginStart=dp(6)
            })
            preview.addView(check,FrameLayout.LayoutParams(dp(23),dp(23),if(circular)Gravity.CENTER else Gravity.TOP or Gravity.END).apply{
                if(!circular){topMargin=dp(6);marginEnd=dp(6)}
            })
            put(preview,if(gridMode)MATCH else dp(110),dp(82))
            val captions=column().apply{pad(if(gridMode)5 else 11,4);put(name);put(detail)}
            name.maxLines=2;name.ellipsize=TextUtils.TruncateAt.END;detail.oneLine()
            val labelRow=row().apply{put(captions,0,WRAP,1f);playTrack?.let{put(it,dp(42),dp(42))};put(extra,dp(38),dp(46))}
            if(gridMode)put(labelRow) else put(labelRow,0,WRAP,1f)
            minimumHeight=dp(54)
        }
        fun bind(e:Entry,width:Int,lastPlayed:Boolean){
            val rowSize=listOf(82,110,145)[prefs.getInt(navKey("size"),1)]
            val px=if(gridMode)width.coerceAtLeast(dp(80)) else dp(rowSize)
            val edge=if(gridMode)px-paddingLeft-paddingRight else if(e.audio)dp(listOf(46,54,66)[prefs.getInt(navKey("size"),1)]) else px
            val w=if(gridMode)MATCH else edge
            val h=if(e.audio)edge else (edge*.5625f).toInt()
            if(preview.layoutParams.width!=w||preview.layoutParams.height!=h)preview.layoutParams=LayoutParams(w,h)
            uri=e.uri
            recent=lastPlayed
            playTrack?.click{if(selected.isNotEmpty())selectEntry(e)else open(e)}
            preview.visibility=if(flag(navKey("thumb"),true))VISIBLE else GONE
            if(preview.visibility==VISIBLE)repo.image(image,e,true) else repo.clearImage(image)
            badge.removeCallbacks(expire)
            val fresh=!flag("incognito")&&unseen(e)
            if(fresh&&!e.audio&&preview.visibility==VISIBLE){
                badge.text="NEW";badge.visibility=VISIBLE
                expiry=e.discoveredAt+newDays*86400000L
                if(isAttachedToWindow)badge.postDelayed(expire,(expiry-System.currentTimeMillis()).coerceAtLeast(0))
            }else expire.run()
            name.text=if(flag(navKey("ext")))e.name else e.title
            detail.text=listOf(if(e.audio)e.artist.orEmpty() else "",if(lastPlayed)"LAST" else if(fresh&&badge.visibility!=VISIBLE)"NEW" else "",if(knownDuration(e)>0)LibraryRules.clock(knownDuration(e))else "",if(e.pixels>0)"${e.pixels}p" else e.ext,e.size).filter{it.isNotBlank()}.joinToString(" · ")
            background=when{
                recent->round((accent and 0xFFFFFF) or 0x19000000,radius).apply{setStroke(dp(1),(accent and 0xFFFFFF) or 0x70000000)}
                !gridMode->if(glass)surface(radius,palette.panel)else round(palette.panel,radius)
                glass->frost(radius)
                else->null
            }
            updateCheck(false)
            extra.click{if(selected.isNotEmpty())selectEntry(e)else itemMenu(e)}
            click{if(selected.isNotEmpty())selectEntry(e)else open(e)}
            setOnLongClickListener{selectEntry(e);true}
        }
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            if(selection.alpha>0){
                selection.setBounds(0,0,width,height)
                selection.draw(canvas)
            }
        }
        private fun selectionProgress(t:Float){
            selection.alpha=(255*t).roundToInt()
            tint.alpha=t;check.alpha=t
            check.scaleX=.78f+.22f*t;check.scaleY=check.scaleX
            invalidate()
        }
        fun updateCheck(animate:Boolean){
            val on=uri in selected
            val changed=isSelected!=on
            isSelected=on
            stateDescription=if(on)"Selected" else null
            name.setTextColor(if(recent||flag("fav:"+uri))accent else palette.ink)
            val noImage=preview.visibility!=VISIBLE
            extra.visibility=if(selected.isEmpty()||noImage)VISIBLE else INVISIBLE
            playTrack?.visibility=if(selected.isEmpty())VISIBLE else INVISIBLE
            extra.setImageResource(if(noImage&&on)R.drawable.ic_check else if(gridMode)R.drawable.ic_ellipsisvertical else R.drawable.library_more)
            extra.contentDescription=if(selected.isEmpty())"File actions" else if(on)"Deselect" else "Select"
            if(animate&&!changed)return
            selectionMotion?.cancel();selectionMotion=null
            val alpha=if(on)1f else 0f
            if(animate&&changed&&moves){
                selectionMotion=android.animation.ValueAnimator.ofFloat(check.alpha,alpha).apply{
                    duration=if(on)175L else 135L
                    interpolator=android.view.animation.DecelerateInterpolator()
                    addUpdateListener{selectionProgress(it.animatedValue as Float)}
                    start()
                }
            }else selectionProgress(alpha)
        }
    }
    fun toggleFav(e:Entry){
        if(collections.privateEntry(e))return popup("Favorites are off in Private")
        set("fav:"+e.uri,!starred(e));renderList()
    }
    fun itemMenu(e:Entry){
        sheet(e.title){
            put(tile("Play",res=R.drawable.ic_play){open(e)})
            put(tile(if(starred(e))"Unstar" else "Star",res=R.drawable.ic_star){toggleFav(e)})
            put(tile("Organize & privacy",res=R.drawable.ic_librarybig){collections.actions(e,false)})
            put(tile("Copy, move or delete",res=R.drawable.ic_folder){exports.batch(listOf(e))})
            put(tile("File tools & export",res=R.drawable.ic_slidershorizontal){exports.show(e,resumeAt(e))})
            put(tile("Select multiple",res=R.drawable.ic_check){selectEntry(e)})
            put(tile("File details",listOf(e.name,e.folder,e.ext,e.size).joinToString(" · "),R.drawable.ic_info){exports.details(e)})
            if(resumeAt(e)>0)put(tile("Start from beginning"){saveTime(e,0,0);open(e)})
        }
    }
    private fun open(e:Entry,play:Boolean=true){
        if(e.audio&&audio()&&(artist!=null||atLibraryRoot()&&musicPage==MusicPage.TRACKS)){
            val track=filesShown.indexOfFirst{it.uri==e.uri}
            if(track>=0){playQueue(filesShown,track,play);return}
        }
        val source=if(e.parent.isBlank())listOf(e)else catalog.filter{it.audio==e.audio && it.parent==e.parent&&collections.visible(it)}
        val queue=LibraryRules.sort(source,0,false)
        playQueue(queue.ifEmpty{listOf(e)},queue.indexOfFirst{it.uri==e.uri}.coerceAtLeast(0),play)
    }
    fun playQueue(entries:List<Entry>,index:Int,play:Boolean=true){
        if(index !in entries.indices)return
        closeSettings()
        session?.close()
        if(entries.any{collections.privateEntry(it)})window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        repo.pauseLibrary(true)
        val player=Watch(this,entries,index)
        session=player;player.start(index,play)
    }
    fun allEntries()=catalog
    private lateinit var navigation:LibraryDock
    private lateinit var selectionTop:LinearLayout
    private lateinit var selectionFooter:LinearLayout
    private fun selectEntry(e:Entry){
        if(!selected.add(e.uri))selected.remove(e.uri)
        updateSelection()
    }
    private fun clearSelection(){
        selected.clear()
        updateSelection()
    }
    // Keep the adapter, its recycled views and the exact scroll offset through every selection.
    private fun updateSelection(animate:Boolean=true){
        val on=selected.isNotEmpty()
        val transition=(selectionTop.visibility==View.VISIBLE)!=on
        for(v in listOf(header.getChildAt(0),navigation))v.visibility=if(on)View.GONE else View.VISIBLE
        for(v in listOf(selectionTop,selectionFooter)){
            v.visibility=if(on)View.VISIBLE else View.GONE
            v.removeAllViews()
        }
        if(transition){
            if(on){
                currentFocus?.clearFocus()
                window.insetsController?.hide(WindowInsets.Type.ime())
            }
            if(moves&&animate)for(v in if(on)listOf(selectionTop,selectionFooter)else listOf(header.getChildAt(0),navigation)){
                v.animate().cancel()
                v.alpha=0f;v.translationY=if(v.parent===footer)dp(16).toFloat() else -dp(6).toFloat()
                v.animate().alpha(1f).translationY(0f).setDuration(185)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
        }
        grid?.let{list->
            for(i in 0 until list.childCount){
                val strip=list.getChildAt(i) as? LinearLayout?:continue
                for(j in 0 until strip.childCount)(strip.getChildAt(j) as? LibraryTile)?.updateCheck(animate)
            }
        }
        if(!on)return
        val items=filesShown.filter{it.uri in selected}
        val all=items.size==filesShown.size
        val remove=items.all(::starred)
        fun act(run:(List<Entry>)->Unit){
            val available=items.filter(collections::visible)
            clearSelection()
            if(available.isNotEmpty())run(available)
        }
        selectionTop.apply{
            put(navButton(R.drawable.ic_x,"Clear selection"){clearSelection()},dp(44),dp(48))
            put(label("${items.size} / ${filesShown.size} selected",17,strong=true).apply{
                oneLine();setAutoSizeTextTypeUniformWithConfiguration(11,17,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            },0,dp(44),1f)
            put(navButton(R.drawable.ic_play,"Play selected"){act{playQueue(it,0)}},dp(44),dp(48))
            put(navButton(R.drawable.ic_star,if(remove)"Remove from favorites" else "Add to favorites"){
                setFavorites(items,!remove)
            }.apply{if(remove)setColorFilter(accent)},dp(44),dp(48))
            put(navButton(R.drawable.ic_ellipsisvertical,"Selection options"){
                sheet("${items.size} selected"){
                    if(items.size==1)put(tile("File details",res=R.drawable.ic_info){exports.details(items.first())})
                    put(tile("Organize & privacy",res=R.drawable.ic_librarybig){act(collections::batch)})
                    put(tile("File operations",res=R.drawable.ic_folder){act(exports::batch)})
                }
            },dp(44),dp(48))
        }
        fun action(icon:Int,desc:String,enabled:Boolean=true,block:()->Unit){
            selectionFooter.put(navButton(icon,desc,block).apply{
                pad(11);tooltipText=contentDescription;isEnabled=enabled
                if(!enabled)alpha=.32f
                if(icon==R.drawable.ic_trash2)setColorFilter(if(light)shade("BD283B") else shade("FF8491"))
                if(icon==R.drawable.selection_all&&all)setColorFilter(accent)
            },0,dp(48),1f)
        }
        action(R.drawable.selection_all,if(all)"Deselect all" else "Select all"){
            if(all)clearSelection()else{selected.addAll(filesShown.map{it.uri});updateSelection()}
        }
        action(R.drawable.selection_move,"Move to folder"){act{exports.chooseDestination(it,true)}}
        action(R.drawable.selection_copy,"Copy to folder"){act{exports.chooseDestination(it,false)}}
        action(R.drawable.ic_listvideo,"Add to playlist"){act{list->collections.chooseList(list.map{it.uri})}}
        action(R.drawable.selection_share,"Share"){act(exports::share)}
        action(R.drawable.ic_pencil,"Rename",items.size==1){act{exports.rename(it.single())}}
        action(R.drawable.ic_trash2,"Delete"){act(exports::deleteSelection)}
    }
    private fun setFavorites(entries:List<Entry>,add:Boolean){
        val edit=prefs.edit()
        for(item in entries)edit.putBoolean("fav:"+item.uri,add)
        edit.apply()
        clearSelection()
        if(onlyStars&&!add)renderList()
        popup(if(add)"Added to favorites" else "Removed from favorites")
    }
    fun onPrivateMoved(moved:List<Entry>){
        if(moved.isEmpty())return
        val entries=collections.aliases(moved)
        val uris=entries.mapTo(hashSetOf()){it.uri}
        if(session?.queue?.any{it.uri in uris}==true)exitPlayer()
        if(standaloneVideo?.uri in uris)standaloneVideo=null
        catalog=catalog.filterNot{it.uri in uris}
        pendingDetails.keys.removeAll(uris)
        selected.removeAll(uris)
        val edit=prefs.edit()
        for(e in entries){
            collections.onFileChanged(e,null)
            for(prefix in listOf("seen:","duration:","resume:","fav:","marks:","lastTitle:","lastAudio:"))
                edit.remove(prefix+e.uri)
        }
        edit.apply()
        repo.forget(entries)
        renderList()
        refresh()
    }
    fun onFileChanged(e:Entry,newUri:String?){
        selected.remove(e.uri)
        collections.onFileChanged(e,newUri)
        if(newUri!=e.uri){
            val edit=prefs.edit()
            for(key in listOf("seen:","duration:","resume:","fav:","marks:","lastTitle:","lastAudio:")){
                val from=key+e.uri
                if(newUri!=null)when(val value=prefs.all[from]){
                    is Boolean->edit.putBoolean(key+newUri,value)
                    is Long->edit.putLong(key+newUri,value)
                    is String->edit.putString(key+newUri,value)
                    is Set<*>->edit.putStringSet(key+newUri,value.filterIsInstance<String>().toSet())
                }
                if(newUri!=null||key !in listOf("seen:","lastTitle:","lastAudio:"))edit.remove(from)
            }
            edit.apply()
        }
        uiHandler.removeCallbacks(changed);uiHandler.postDelayed(changed,400)
    }
    fun exitPlayer(){
        session?.close();session=null
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        renderMini();renderList()
    }
    fun playerMinimized(){renderMini();renderList()}
    internal fun showLibraryUnderPlayer(show:Boolean){
        revealingLibrary=show
        val full=session?.full==true
        (body.parent as View).apply{
            visibility=if(full&&!show)View.INVISIBLE else View.VISIBLE
            importantForAccessibility=if(full)View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }
    private inner class MiniPlayer:LinearLayout(this@MainActivity){
        private val art=MusicCover(this@MainActivity,true)
        private val placeholder=ImageView(context).apply{
            setImageResource(R.drawable.ic_music2);setColorFilter(palette.ink);pad(11)
        }
        private val title=label("",14,strong=true).apply{oneLine()}
        private val artistName=label("",12,palette.muted).apply{oneLine()}
        private val play=glyph(R.drawable.ic_play,"Play"){session?.toggle()}
        private val next=glyph(R.drawable.ic_skipforward,"Next"){session?.command(Key.NEXT)}
        private var track:Entry?=null
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
            val width=minOf(dp(314),MeasureSpec.getSize(widthMeasureSpec))
            super.onMeasure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),heightMeasureSpec)
        }
        init{
            gravity=Gravity.CENTER_VERTICAL;visibility=GONE
            background=floatingSurface(28);pad(4,3)
            put(FrameLayout(context).apply{
                contentDescription=localize("Expand");click{session?.expand()}
                addView(placeholder,MATCH,MATCH)
                addView(art,FrameLayout.LayoutParams(dp(40),dp(40),Gravity.CENTER))
                art.onReady={placeholder.visibility=INVISIBLE}
            },dp(48),dp(48))
            put(column().apply{
                gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(48);pad(5,1)
                put(title);put(artistName)
                click{session?.expand()}
            },0,WRAP,1f)
            put(play,dp(48),dp(48))
            put(next,dp(48),dp(48))
            put(glyph(R.drawable.ic_x,"Close"){exitPlayer()},dp(48),dp(48))
        }
        fun bind(p:Watch?){
            if(p==null||p.full||!p.now.audio){
                if(track!=null){repo.clearImage(art);track=null;title.text="";artistName.text=""}
                visibility=GONE
                return
            }
            visibility=VISIBLE
            if(track!=p.now){
                track=p.now
                placeholder.visibility=VISIBLE
                thumbnail(art,p.now)
            }
            val name=p.musicTitle
            val by=p.musicArtist
            if(title.text!=name)title.text=name
            if(artistName.text!=by)artistName.text=by
            val active=p.wantsPlay
            if(play.tag!=active){
                play.tag=active
                play.setImageResource(if(active)R.drawable.ic_pause else R.drawable.ic_play)
                play.contentDescription=localize(if(active)"Pause" else "Play")
            }
            next.visibility=if(p.queue.size>1)VISIBLE else GONE
            next.isEnabled=p.canSkipForward
            next.alpha=if(next.isEnabled)1f else .4f
        }
    }
    fun renderMini(){
        val full=session?.full==true
        showLibraryUnderPlayer(full&&revealingLibrary)
        repo.pauseLibrary(full)
        updateDock()
        if(!full&&session!=null&&::header.isInitialized)setCompact(false)
        mini?.bind(session)
    }
    fun includeDestination(uri:Uri,kinds:List<Boolean>){
        runCatching{for(music in kinds)repo.grant(uri,if(music)1 else 0,true)}
            .onFailure{popup("Select the destination in Settings to keep access.")}
    }
    fun sources(r:Int){
        sheet(if(r==0)"Video folders" else "Audio folders"){
            put(tile("Add folder","Select a folder using the system picker",R.drawable.ic_folderplus){pick(r+10)})
            put(tile("Allow file editing","Choose a folder to grant read and write access",R.drawable.ic_pencil){pick(30+r)})
            repo.grants(r).forEach{tree->
                put(tile(repo.label(tree),"${catalog.count{it.source==tree&&it.audio==(r==1)}} files · Manage access",R.drawable.ic_folder){
                    sheet(repo.label(tree)){
                        put(tile("Remove ${if(r==0)"video" else "audio"} access","Original files are untouched",R.drawable.ic_trash2){
                            if(session?.now?.source==tree){exitPlayer()}
                            repo.revoke(tree,r);catalog=catalog.filterNot{it.source==tree&&it.audio==(r==1)}
                            folder=null
                            refresh()
                            showLibrary()
                        })
                        if(tree !in repo.grants(1-r))put(tile(if(r==0)"Also allow audio" else "Also allow video"){
                            runCatching{repo.grant(Uri.parse(tree),1-r);refresh(true)}.onFailure{popup("Select this folder again to restore access")}
                        })
                    }
                })
            }
        }
    }
    private var settingsHost:FrameLayout?=null
    private var settingsScroll:ScrollView?=null
    private var page=PreferencePage.ROOT
    fun settings()=showSettings(PreferencePage.ROOT)
    private fun closeSettings(){
        settingsHost?.let{root.removeView(it)}
        settingsHost=null;settingsScroll=null
        body.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }
    private fun settingsBack(){
        if(page==PreferencePage.ROOT)closeSettings() else settings()
    }
    private fun languageChoice(audio:Boolean):View{
        val key=if(audio)"audioLanguage" else "subtitleLanguage"
        val title=if(audio)"Preferred audio language" else "Preferred subtitle language"
        val selected=prefs.getString(key,"").orEmpty()
        fun name(code:String)=if(code.isEmpty())"Automatic" else java.util.Locale.forLanguageTag(code).displayLanguage
        return tile(title,name(selected),if(audio)R.drawable.ic_audiolines else R.drawable.ic_captions){
            val common=listOf("","en","ur","hi","ar","bn","pa","ta","te","ml","ja","ko","zh","es","fr","de","tr","fa","pt","ru")
            val rest=java.util.Locale.getISOLanguages().filter{it !in common}.sortedBy(::name)
            fun choose(code:String){
                set(key,code)
                session?.applyLanguages()
                showSettings(page)
            }
            options(title,common.map(::name)+"Other languages",common.indexOf(selected)){i->
                if(i<common.size)choose(common[i]) else options(title,rest.map(::name),rest.indexOf(selected)){choose(rest[it])}
            }
        }
    }
    private fun showSettings(next:PreferencePage){
        val same=settingsHost!=null&&next==page
        val priorScroll=if(same)settingsScroll?.scrollY?:0 else 0
        dialog?.dismiss()
        closeSettings()
        page=next
        val host=FrameLayout(this).apply{
            background=backdrop();isClickable=true
            setPadding(insets.left,insets.top,insets.right,insets.bottom)
        }
        settingsHost=host
        root.addView(host,MATCH,MATCH)
        body.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val pageBody=column()
        host.addView(pageBody,MATCH,MATCH)
        val title=row().apply{
            pad(6,4)
            put(glyph(R.drawable.ic_arrowleft,"Back"){settingsBack()},dp(46),dp(46))
            put(label(next.title,22,strong=true).apply{oneLine();pad(6,0)},0,WRAP,1f)
            if(next!=PreferencePage.ROOT)put(glyph(R.drawable.ic_x,"Close settings"){closeSettings()},dp(46),dp(46))
            else put(ImageView(context).apply{setImageResource(R.drawable.mark)},dp(40),dp(40))
        }
        pageBody.put(title)
        val contents=column().apply{pad(14,8)}
        val rows=column().apply{
            background=if(glass)frost(24) else round(palette.panel,20)
            pad(5,6)
        }
        contents.put(rows)
        with(rows){
            fun toggle(title:String,key:String,default:Boolean=true,after:()->Unit={}){
                put(preferenceToggle(title,key,default){
                    after();session?.settingsChanged()
                })
            }
            fun note(text:String)=put(label(text,14,palette.muted).apply{pad(14,10)})
            fun choice(title:String,key:String,labels:List<String>,default:Int=0,after:()->Unit={}){
                val index=prefs.getInt(key,default).coerceIn(labels.indices)
                put(tile(title,labels[index]){
                    options(title,labels,index){value->
                        set(key,value);after();showSettings(next)
                    }
                })
            }
            fun range(title:String,key:String,default:Int,limits:IntRange,format:(Int)->String){
                val current=prefs.getInt(key,default).coerceIn(limits)
                val caption=label("$title · ${format(current)}",15,strong=true).apply{pad(14,6)}
                put(caption)
                put(slider(current-limits.first,limits.last-limits.first){v->
                    val value=v+limits.first
                    set(key,value);caption.text="$title · ${format(value)}"
                    if(key=="newDays")renderList()
                }.apply{contentDescription=title})
            }
            when(next){
                PreferencePage.ROOT->for(section in PreferencePage.entries.drop(1)){
                    val row=tile(section.title,section.detail,section.icon){showSettings(section)} as LinearLayout
                    row.put(ImageView(context).apply{
                        setImageResource(R.drawable.ic_chevronright);setColorFilter(palette.muted)
                        if(root.layoutDirection==View.LAYOUT_DIRECTION_RTL)scaleX=-1f
                    },dp(19),dp(19))
                    put(row)
                }
                PreferencePage.THEMES->{
                    themeRows()
                    section(this,"Library shortcuts")
                    toggle("Show Audio tab","showMusic"){if(!flag("showMusic",true)&&audio()){role=0;resetBrowser();tab=0};showLibrary()}
                    toggle("Show recently played shortcuts","showRecent"){renderList()}
                    toggle("Show resume button","resumeButton"){showLibrary()}
                }
                PreferencePage.VIDEO->{
                    toggle("Resume position","resume")
                    toggle("Autoplay next","autoNext"){set("endMode",if(flag("autoNext",true))1 else 4)}
                    choice("Screen orientation","orientationMode",orientations,orientationMode){session?.applyOrientation()}
                    toggle("Automatic picture in picture","autoPip",false)
                    toggle("Remember brightness","rememberBrightness",false){session?.restoreBrightness()}
                    toggle("Remember aspect ratio","rememberRatio")
                    toggle("Remember speed per video","rememberSpeed")
                    toggle("Remember audio and subtitle tracks","rememberTracks")
                    toggle("Match display frame rate when seamless","matchFps")
                    toggle("Fast seeking","fastSeek",false)
                    toggle("Keep videos playing in background","background",false){session?.clearBackgroundOverride()}
                    toggle("Remember background play changes","rememberBackground")
                    put(tile("Default speed",rateLabel(defaultSpeed),R.drawable.ic_gauge){
                        speedPicker("Default speed",defaultSpeed){
                            set("speed",it);session?.settingsChanged();showSettings(next)
                        }
                    })
                    note("Decoder and performance · applies to new players")
                    choice("Video decoder","decoder",decoderNames)
                    note("Auto tries Android first. HW requires hardware. HW+ allows fallback. SW uses LibVLC software decoding.")
                    toggle("Tunneled playback when supported","tunneling",false)
                    note("Tunneling works at 1× on supported tracks. Changing speed turns it off for the current movie.")
                    choice("Screenshot format","shotFormat",listOf("PNG","JPEG","WebP"))
                    choice("Screenshot name","shotName",listOf("Video title and playback position","Video title and date","Riffwren and date"))
                }
                PreferencePage.AUDIO->{
                    put(languageChoice(true))
                    put(tile("Equalizer","10 bands and preamp",R.drawable.ic_slidersvertical){musicEqualizer()})
                    toggle("Background audio","audioBackground")
                    note("Keep music playing when you lock the screen or switch apps. Private items always stop when you leave.")
                    toggle("Level volume automatically","normalize",false)
                    toggle("Mix stereo to mono","mono",false)
                    val value=prefs.getInt("balance",0)
                    val balance=label("Stereo balance · $value",15,strong=true).apply{pad(13)}
                    put(balance)
                    put(slider(value+100,200){v->
                        set("balance",v-100);balance.text="Stereo balance · ${v-100}";session?.applyAudioPreferences()
                    }.apply{contentDescription="Stereo balance"})
                    put(tile("Center balance",res=R.drawable.ic_audiolines){
                        set("balance",0);session?.applyAudioPreferences();showSettings(next)
                    })
                }
                PreferencePage.CONTROLS->{
                    toggle("Hold video to change speed","hold")
                    put(tile("Hold speed",rateLabel(holdSpeed),R.drawable.ic_chevronsright){
                        speedPicker("Hold speed",holdSpeed,true){
                            set("holdRate",it);session?.relayout();showSettings(next)
                        }
                    })
                    note("Hold and slide sideways to choose a speed. Lift your finger to remember it and return to normal playback.")
                    toggle("Swipe horizontally to seek","seekSwipe",flag("swipe",true))
                    toggle("Swipe left side for brightness","brightnessSwipe",flag("swipe",true))
                    toggle("Swipe right side for volume","volumeSwipe",flag("swipe",true))
                    toggle("Double tap sides to skip","skip")
                    range("Fast forward and rewind","skipSeconds",10,1..120){"$it s"}
                    toggle("Ignore gestures at screen edges","edgeSafe")
                    toggle("Hide controls during playback","hide"){showSettings(next)}
                    if(flag("hide",true))range("Controller timeout","hideTicks",9,2..60){"${it/2f} s"}
                    toggle("Show clock","showClock",flag("status",true))
                    toggle("Show battery percentage","showBattery",flag("status",true))
                    toggle("Show remaining time","remaining")
                    note("Use More → Edit controls during a video to move buttons in each orientation.")
                }
                PreferencePage.CAPTIONS->{
                    put(languageChoice(false))
                    toggle("Show subtitles by default","showSubs")
                    note("Applies when a video opens. You can still choose a track during playback.")
                    toggle("Auto-load matching subtitles","autoSubs")
                    put(tile("Reset subtitle position","Drag subtitles up or down during playback",R.drawable.ic_captions){
                        resetCaptionPosition();session?.refreshCaptions();showSettings(next)
                    })
                    val enabled=getSystemService(android.view.accessibility.CaptioningManager::class.java)?.isEnabled==true
                    toggle("Use system caption style","captionSystem",enabled){showSettings(next)}
                    put(tile("Android caption preferences",res=R.drawable.ic_captions){
                        runCatching{startActivity(Intent(android.provider.Settings.ACTION_CAPTIONING_SETTINGS))}
                            .onFailure{popup("Caption preferences unavailable")}
                    })
                    toggle("Use embedded text styles","embeddedStyles",false)
                    if(!flag("captionSystem",enabled)){
                    choice("Subtitle font","captionFamily",captionFamilies){session?.refreshCaptions()}
                    choice("Text colour","captionColor",captionColours){session?.refreshCaptions()}
                    toggle("Bold","captionBold")
                    toggle("Outline","captionOutline",false)
                    toggle("Background","captionBox")
                    }
                    for((key,text,range) in listOf(Triple("fontSize","Text size",10..36),Triple("captionBottom","Position from bottom",1..75))){
                        val value=prefs.getInt(key,if(key=="fontSize")18 else 12)
                        val lbl=label("$text · $value",15,strong=true).apply{pad(12,6)}
                        put(lbl);put(slider(value-range.first,range.last-range.first){v->
                            val size=v+range.first
                            if(key=="captionBottom")resetCaptionPosition(size) else set(key,size)
                            lbl.text="$text · $size";session?.refreshCaptions()
                        }.apply{contentDescription=text})
                    }
                    put(tile("Reset subtitle size","18 sp"){set("fontSize",18);session?.refreshCaptions();showSettings(next)})
                    put(tile("Text encoding",Captions.charsets[prefs.getInt("subEncoding",0)]){
                        options("Text encoding",Captions.charsets,prefs.getInt("subEncoding",0)){set("subEncoding",it);showSettings(next)}
                    })
                }
                PreferencePage.LIBRARY->{
                    put(tile("Video folders","${repo.grants(0).size} selected",R.drawable.ic_folder){sources(0)})
                    put(tile("Audio folders","${repo.grants(1).size} selected",R.drawable.ic_music2){sources(1)})
                    put(tile("Manage excluded folders","Hide or restore library folders",R.drawable.ic_folder){collections.exclusions()})
                    toggle("Record video watch history","watchHistory"){renderList()}
                    toggle("Mark last played media","markLast"){renderList()}
                    range("Mark new media","newDays",2,0..30){if(it==0)"Off" else if(it==1)"1 day" else "$it days"}
                    put(tile("Library layout",res=R.drawable.ic_layoutgrid){layoutOptions()})
                    put(tile("Library refresh","Scan selected folders",R.drawable.ic_refreshcw){refreshMenu()})
                    put(tile("Scan device media","Optional access to videos and music",R.drawable.ic_search){tools.device()})
                    put(tile("Playback history","Recently played videos and audio",R.drawable.ic_history){
                        closeSettings();tab=3;resetBrowser();showLibrary()
                    })
                    put(tile("Storage & duplicates",res=R.drawable.ic_layers){tools.storage()})
                    put(tile("Recycle bin",res=R.drawable.ic_trash2){exports.trash()})
                    put(tile("Open a file",res=R.drawable.ic_fileplay){pick(12)})
                }
                PreferencePage.PREVIEWS->{
                    choice("Video thumbnail frame","previewMode",listOf("Automatic","First frame","10% into video","Middle of video")){
                        repo.resetPreviews(false);renderList();prepareThumbnails()
                    }
                    note("Automatic uses Android previews first and skips black opening frames. Specific positions use the nearest available frame.")
                    toggle("Show video thumbnails","0_thumb"){renderList();prepareThumbnails()}
                    toggle("Show music artwork","1_thumb"){renderList();prepareThumbnails()}
                    toggle("Preload thumbnails","preload"){prepareThumbnails()}
                    note("Prepare video previews and album covers across folders while browsing. Pauses during full-screen playback and in incognito mode.")
                    put(tile("Clear thumbnail cache","Remove saved previews and album covers",R.drawable.ic_refreshcw){
                        repo.resetPreviews(true);renderList();prepareThumbnails();popup("Thumbnail cache reset")
                    })
                }
                PreferencePage.ADVANCED->{
                    put(tile("Privacy & backup","Hidden files, locked collection and backups",R.drawable.ic_lockkeyhole){collections.show()})
                    toggle("Incognito playback","incognito",false){showLibrary();prepareThumbnails()}
                    toggle("Reduce motion","reduceMotion",false)
                    put(tile("Language & accessibility",res=R.drawable.ic_captions){tools.accessibility()})
                    put(tile("Local diagnostics",res=R.drawable.ic_info){tools.diagnostics()})
                }
                PreferencePage.ABOUT->{
                    put(ImageView(context).apply{setImageResource(R.drawable.mark);pad(6)},MATCH,dp(90))
                    put(ImageView(context).apply{
                        setImageResource(if(light)R.drawable.riffwren_wordmark_light else R.drawable.riffwren_wordmark)
                        contentDescription="Riffwren"
                    },MATCH,dp(36))
                    put(label("0.1.18  ·  Offline player\nDeveloped by Danial.M",14,palette.muted).apply{gravity=Gravity.CENTER;pad(6)})
                    note("Video and audio playback with Media3 1.11.1 and Android decoders. Compatibility playback uses a rebuilt LibVLC with GPL modules. No network access or telemetry.")
                    put(label("Open-source notices",17,strong=true).apply{pad(13)})
                    note(assets.open("NOTICES.txt").bufferedReader().use{it.readText()})
                }
            }
        }
        val scroll=ScrollView(this).apply{hideScrollBars();addView(contents)}
        settingsScroll=scroll
        pageBody.put(scroll,MATCH,0,1f)
        if(priorScroll>0)scroll.post{scroll.scrollTo(0,priorScroll)}
        if(moves&&!same){
            pageBody.translationX=dp(if(next==PreferencePage.ROOT)-12 else 20).toFloat()
            pageBody.alpha=.35f
            pageBody.animate().translationX(0f).alpha(1f).setDuration(215)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }
    private fun refreshMenu(){
        sheet("Library refresh"){
            put(tile("Refresh now","${catalog.size} accessible files",R.drawable.ic_refreshcw){refresh(true)})
            put(onOff("Refresh on return","auto",true){refreshMenu()})
            put(onOff("Index in the background","backgroundIndex"){IndexJob.configure(this@MainActivity);refreshMenu()})
            put(label("When enabled, media changes can trigger a scan while Riffwren is closed. Only selected sources are checked.",14,palette.muted).apply{pad(12,5)})
            put(onOff("Include subfolders","recursive",true){refresh();refreshMenu()})
            put(onOff("Show hidden files","hidden"){refresh();refreshMenu()})
            put(onOff("Respect .nomedia","nomedia",true){refresh();refreshMenu()})
            put(label("Riffwren opens your saved library and checks for changes in the background. Refresh on return applies when you switch back to the app.",14,palette.muted).apply{pad(13)})
        }
    }
    private fun layoutOptions(){
        val order=listOf("Title","Date added or modified","File size","Type","Path","Duration","Last played")
        sheet("Library layout"){
            if(browsingFolders())put(onOff("Folder grid",navKey("folderGrid"),true){showLibrary();layoutOptions()})
            if(browsingArtists())put(onOff("Artist grid",navKey("artistGrid")){showLibrary();layoutOptions()})
            else put(onOff("File grid",navKey("grid"),!audio()){showLibrary();layoutOptions()})
            put(tile("Item size",listOf("Small","Medium","Large")[prefs.getInt(navKey("size"),1)],R.drawable.ic_rows3){
                options("Item size",listOf("Small","Medium","Large"),prefs.getInt(navKey("size"),1)){set(navKey("size"),it);showLibrary()}
            })
            put(tile("Sort files by",order[prefs.getInt(navKey("sort"),1)],R.drawable.ic_arrowupdown){
                options("Sort by",order,prefs.getInt(navKey("sort"),1)){set(navKey("sort"),it);renderList()}
            })
            if(!audio())put(tile("Minimum resolution",listOf("Any","720p","1080p","2160p")[prefs.getInt(navKey("quality"),0)]){
                options("Minimum resolution",listOf("Any","720p","1080p","2160p"),prefs.getInt(navKey("quality"),0)){set(navKey("quality"),it);renderList()}
            })
            val lengths=listOf("Any","Under 10 minutes","10 to 60 minutes","One hour or longer")
            put(tile("Duration",lengths[prefs.getInt(navKey("length"),0)]){
                options("Duration",lengths,prefs.getInt(navKey("length"),0)){set(navKey("length"),it);renderList()}
            })
            put(onOff("Reverse order",navKey("reverse")){renderList();layoutOptions()})
            put(tile("Thumbnails and cache",res=R.drawable.ic_image){showSettings(PreferencePage.PREVIEWS)})
            put(onOff("Show extension",navKey("ext")){renderList();layoutOptions()})
        }
    }
    fun playbackPrefs()=showSettings(PreferencePage.CONTROLS)
    fun skins(){
        sheet("Player themes"){
            controlSamples(this)
            section(this,"Player accent")
            accentSamples(this,true)
        }
    }
    fun themes(){sheet("Themes & background"){themeRows()}}
    private fun chooseFolderStyle(){
        sheet("Folder style"){
            for(shape in FolderStyle.entries){
                val preview=FolderArtwork(this@MainActivity,libraryStyle,shape).apply{
                    bind(0,8,false,0)
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val row=tile(shape.title,selected=folderStyle==shape){
                    set("folderStyle",shape.ordinal)
                    showLibrary()
                } as LinearLayout
                row.addView(preview,0,LinearLayout.LayoutParams(dp(64),dp(55)))
                put(row)
            }
        }
    }
    private fun LinearLayout.themeRows(){
        put(tile("Folder style",folderStyle.title,R.drawable.ic_folder){chooseFolderStyle()})
        put(tile("Folder color",folderColor.title,R.drawable.ic_palette){chooseFolderColor(folderStyle)})
        val current=if(prefs.contains("accent"))accentNames[accentIndex] else "Theme default"
        put(tile("Library accent",current,R.drawable.ic_layers){
            sheet("Library accent"){accentSamples(this,false)}
        })
        put(tile("Player themes","Button shapes and accent colors",R.drawable.ic_sun){skins()})
        themeSamples(this)
        section(this,"Background")
        if(solid){
            put(label("Choose a different theme to show a background image.",14,palette.muted).apply{pad(13)})
            return
        }
        put(tile("Choose image","A resized copy stays in private app storage",R.drawable.ic_image){pick(20)})
        wallpaper?.let{bitmap->
            put(tile("Adjust image","Position, zoom, opacity and blur",R.drawable.ic_slidershorizontal){adjustWallpaper(bitmap,false)})
            for((k,name) in listOf("wallPlayer" to "Behind video","wallLibrary" to "In library"))put(onOff(name,k,true){showLibrary();session?.applyPhoto();themes()})
            put(tile("Remove image"){photo.delete();wallpaper=null;showLibrary();session?.applyPhoto()})
        }
    }
}
