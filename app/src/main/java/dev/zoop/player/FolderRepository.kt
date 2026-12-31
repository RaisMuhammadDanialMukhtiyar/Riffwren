package dev.zoop.player

import android.content.*
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document.*
import android.provider.MediaStore.MediaColumns as M
import android.provider.OpenableColumns
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue
import android.os.Handler
import android.os.Looper
import android.view.View

data class Catalog(val items:List<Entry>, val skipped:List<String>)

class FolderRepository(context:Context, private val prefs:SharedPreferences){
    private val app=context.applicationContext
    private val resolver=app.contentResolver
    private val index=LibraryIndex(app)
    private val scanner=Executors.newSingleThreadExecutor()
    private var active:CancellationSignal?=null
    private val metadataGate=Object()
    private fun cancelScan(){
        active?.cancel()
        synchronized(metadataGate){metadataGate.notifyAll()}
    }
    private fun workers(count:Int)=ThreadPoolExecutor(count,count,15,TimeUnit.SECONDS,LinkedBlockingQueue<Runnable>())
        .apply{allowCoreThreadTimeOut(true)}
    // Disk hits and album covers must still complete when a vendor video decoder blocks.
    private val cacheReads=workers(1)
    // Cancelling a provider request can call back into another process.
    private val cancellations=workers(1)
    private val providers=workers(2)
    private val artwork=workers(2)
    private val pictures=workers(2)
    private val software=workers(1)
    private val disk=ThumbnailCache(app)
    private val writer=ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,java.util.concurrent.ArrayBlockingQueue<Runnable>(8),
        ThreadPoolExecutor.DiscardPolicy()).apply{allowCoreThreadTimeOut(true)}
    private val decoder=SoftwarePreview()
    private val releaseDecoder=Runnable{if(!software.isShutdown)software.execute{decoder.close()}}
    private val thumbs=object:LruCache<String,Bitmap>(18*1024*1024){
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    fun grants(role:Int) = prefs.getStringSet("folders$role", emptySet()).orEmpty().toSet()
    fun label(tree:String):String = runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(tree)).substringAfterLast(':').substringAfterLast('/')
    }.getOrDefault("Folder")

    fun grant(uri:Uri,role:Int,write:Boolean=false) {
        require(uri.scheme=="content" && DocumentsContract.isTreeUri(uri))
        resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if(write)runCatching{resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_WRITE_URI_PERMISSION)}
        prefs.edit().putStringSet("folders$role",grants(role)+uri.toString()).apply()
    }
    fun revoke(tree:String,role:Int){
        prefs.edit().putStringSet("folders$role",grants(role)-tree).apply()
        if(tree !in grants(1-role))runCatching{
            val uri=Uri.parse(tree)
            val write=resolver.persistedUriPermissions.any{it.uri==uri&&it.isWritePermission}
            resolver.releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or
                if(write)Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        }
        thumbs.evictAll()
    }
    fun inspect(uri:Uri):Entry{
        if(uri.scheme=="file"){
            val file=java.io.File(requireNotNull(uri.path)).canonicalFile
            require(file.path.startsWith("/storage/")&&file.isFile&&file.canRead())
            val type=LibraryRules.kind(file.name,"")
            require(type>=0)
            return Entry(Uri.fromFile(file).toString(),file.name,"Opened file","",type==1,bytes=file.length())
        }
        require(uri.scheme=="content")
        var name=uri.lastPathSegment?.substringAfterLast('/')?:"Media"
        var bytes=0L
        runCatching{resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use{
            if(it.moveToFirst()){name=it.getString(0)?:name;bytes=it.getLong(1)}
        }}
        val mime=runCatching{resolver.getType(uri)}.getOrNull().orEmpty()
        val kind=LibraryRules.kind(name,mime)
        var ratio=0f
        val parent=if(uri.authority==android.provider.MediaStore.AUTHORITY)runCatching{
            val columns=if(kind==0)arrayOf(M.RELATIVE_PATH,M.WIDTH,M.HEIGHT,M.ORIENTATION) else arrayOf(M.RELATIVE_PATH)
            resolver.query(uri,columns,null,null,null)?.use{cursor->
                if(cursor.moveToFirst()){
                    if(kind==0)ratio=LibraryRules.displayRatio(cursor.getInt(1),cursor.getInt(2),cursor.getInt(3))
                    val volume=android.provider.MediaStore.getVolumeName(uri)
                    val id=if(volume=="external_primary"||volume=="external")"primary" else volume.lowercase()
                    "device:"+id+"\n"+cursor.getString(0).orEmpty().trimEnd('/')
                }else null
            }
        }.getOrNull().orEmpty() else ""
        return Entry(uri.toString(),name,"Opened file",parent,kind==1,bytes=bytes,displayRatio=ratio)
    }
    private fun accessible(rows:Collection<Entry>,videos:Set<String>,audio:Set<String>):List<Entry>{
        val trees=resolver.persistedUriPermissions.filter{it.isReadPermission}.mapTo(hashSetOf()){it.uri.toString()}
        fun allowed(role:Int,permission:String)=prefs.getBoolean("device$role",false)&&
            app.checkSelfPermission(permission)==android.content.pm.PackageManager.PERMISSION_GRANTED
        // Limited photo/video grants must be checked by the provider on every scan.
        val deviceVideo=allowed(0,android.Manifest.permission.READ_MEDIA_VIDEO)
        val deviceAudio=allowed(1,android.Manifest.permission.READ_MEDIA_AUDIO)
        return rows.filter{e->
            if(e.source=="MediaStore"){if(e.audio)deviceAudio else deviceVideo}
            else e.source in trees&&e.source in (if(e.audio)audio else videos)
        }
    }
    fun scan(details:(List<Entry>)->Unit,finished:()->Unit={},initial:((List<Entry>)->Unit)?=null,callback:(Catalog)->Unit){
        cancelScan()
        val signal=CancellationSignal()
        active=signal
        val videos=grants(0)
        val audio=grants(1)
        val hidden=prefs.getBoolean("hidden",false)
        val noMedia=prefs.getBoolean("nomedia",true)
        val recursive=prefs.getBoolean("recursive",true)
        val settings=(if(hidden)1 else 0)+(if(noMedia)2 else 0)+(if(recursive)4 else 0)
        scanner.execute{
            val found=linkedMapOf<String,Entry>()
            val errors=linkedSetOf<String>()
            val cols=arrayOf(COLUMN_DOCUMENT_ID,COLUMN_DISPLAY_NAME,COLUMN_MIME_TYPE,COLUMN_LAST_MODIFIED,COLUMN_SIZE)
            try{
                signal.throwIfCanceled()
                val known=runCatching{index.listing(settings)}.getOrDefault(emptyMap())
                if(initial!=null&&known.isNotEmpty()){
                    val cached=runCatching{accessible(known.values,videos,audio)}.getOrDefault(emptyList())
                    if(cached.isNotEmpty()&&!signal.isCanceled)initial(cached)
                }
                val sourceTypes=known.values.mapTo(hashSetOf()){it.source to it.audio}
                val scanTime=System.currentTimeMillis()
                for(source in videos+audio){
                    val root=Uri.parse(source)
                    val pending=ArrayDeque<Pair<String,String>>()
                    val visited=hashSetOf<String>()
                    pending.add(DocumentsContract.getTreeDocumentId(root) to label(source))
                    while(pending.isNotEmpty()){
                        signal.throwIfCanceled()
                        val (id,path)=pending.removeFirst()
                        if(!visited.add(id))continue
                        try{
                            val children=DocumentsContract.buildChildDocumentsUriUsingTree(root,id)
                            val cursor=resolver.query(children,cols,null,null,null,signal)?:error("No response")
                            cursor.use{ c ->
                                if(noMedia){
                                    while(c.moveToNext()){
                                        if(c.getString(1)==".nomedia")return@use
                                        signal.throwIfCanceled()
                                    }
                                    c.moveToPosition(-1)
                                }
                                while(c.moveToNext()){
                                    signal.throwIfCanceled()
                                    val doc=c.getString(0)?:continue
                                    val name=c.getString(1)?:continue
                                    if(!hidden&&name.startsWith("."))continue
                                    val mime=c.getString(2).orEmpty()
                                    if(mime==MIME_TYPE_DIR){
                                        if(recursive)pending.add(doc to "$path/$name")
                                        continue
                                    }
                                    val k=LibraryRules.kind(name,mime)
                                    if(!LibraryRules.roleAllowed(k,source in videos,source in audio))continue
                                    val uri=DocumentsContract.buildDocumentUriUsingTree(root,doc).toString()
                                    val key=if(root.authority=="com.android.externalstorage.documents")doc.substringBefore(':').lowercase()+":"+doc.substringAfter(':') else "${root.authority}:$doc"
                                    found.putIfAbsent(key,Entry(uri,name,path.substringAfterLast('/'),"$source\n$path",k==1,c.getLong(3),c.getLong(4),source))
                                }
                            }
                        }catch(e:OperationCanceledException){throw e}
                        catch(e:Exception){errors.add(label(source))}
                    }
                }
                for(role in 0..1)if(prefs.getBoolean("device$role",false)){
                    try{index.device(role,signal){key,e->
                        val file=found.putIfAbsent(key,e)
                        // Keep the selected folder's URI when the same video is also indexed by Android.
                        if(file!=null&&!file.audio&&e.displayRatio>0f&&file.bytes==e.bytes&&
                            file.modified/1000==e.modified/1000)found[key]=file.copy(displayRatio=e.displayRatio)
                    }}
                    catch(_:Exception){errors.add("Device media")}
                }
                signal.throwIfCanceled()
                val rows=found.values.map{e->
                    signal.throwIfCanceled()
                    val old=known[e.uri]
                    val same=old?.takeIf{it.modified==e.modified&&it.bytes==e.bytes}
                    // On first import only flag recently modified files. Future scans also
                    // recognize newly copied files carrying older modification dates.
                    val added=old?.discoveredAt?.takeIf{it>0}?:when{
                        old!=null->e.modified.takeIf{it in (scanTime-30L*86400000L)..scanTime}?:0L
                        (e.source to e.audio) in sourceTypes->scanTime
                        e.modified in (scanTime-30L*86400000L)..scanTime->e.modified
                        else->0L
                    }
                    e.copy(lengthMs=e.lengthMs.takeIf{it>0}?:same?.lengthMs?:0L,
                        pixels=e.pixels.takeIf{it>0}?:same?.pixels?:0,discoveredAt=added,
                        artist=e.artist?:same?.artist,displayRatio=e.displayRatio.takeIf{it>0f}?:same?.displayRatio?:0f)
                }
                callback(Catalog(rows,errors.toList()))
                if(errors.isEmpty()&&!signal.isCanceled)runCatching{index.saveListing(settings,known,rows,signal)}
                val changes=mutableListOf<Entry>()
                for(e in rows){
                    signal.throwIfCanceled()
                    if(e.lengthMs>0&&(!e.audio||e.artist!=null))continue
                    // Keep the listing available but defer opening each file while watching.
                    synchronized(metadataGate){
                        while(paused&&!signal.isCanceled)metadataGate.wait()
                    }
                    signal.throwIfCanceled()
                    val updated=runCatching{index.read(e)}.getOrNull()?:continue
                    if(updated!=e)changes.add(updated)
                    if(changes.size==32){details(changes.toList());changes.clear()}
                }
                if(changes.isNotEmpty()&&!signal.isCanceled)details(changes)
            }catch(_:OperationCanceledException){}
            catch(_:Exception){if(!signal.isCanceled)callback(Catalog(found.values.toList(),listOf("Folder access")))}
            finally{finished()}
        }
    }
    private fun embeddedCover(data:ByteArray):Bitmap? {
        val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,options)
        if(options.outWidth<=0||options.outHeight<=0)return null
        options.inJustDecodeBounds=false;options.inSampleSize=1
        while(maxOf(options.outWidth,options.outHeight)/options.inSampleSize>720)options.inSampleSize*=2
        return BitmapFactory.decodeByteArray(data,0,data.size,options)
    }
    private val main=Handler(Looper.getMainLooper())
    private val requests=mutableMapOf<String,Picture>()
    private val unavailable=android.util.LruCache<String,Long>(256)
    private class Binding(val entry:Entry,val library:Boolean){
        var retried=false
        var retry:Runnable?=null
    }
    private var paused=false
    private val deferred=mutableSetOf<ImageView>()
    // Share work with visible rows, but never enqueue a decoder job for every
    // file at once. Keep only the pending entries and two low-priority requests.
    private val upcoming=ArrayDeque<Entry>()
    private val warming=mutableSetOf<Picture>()
    private val attempted=android.util.LruCache<String,Boolean>(8192)
    private var foreground=true
    private val prepareNext=Runnable{pumpPreviews()}
    private fun nextPreview(delay:Long=0){
        if(foreground&&!paused&&!pictures.isShutdown&&upcoming.isNotEmpty()&&!main.hasCallbacks(prepareNext))
            main.postDelayed(prepareNext,delay)
    }
    private fun pumpPreviews(){
        if(paused||!foreground||pictures.isShutdown||prefs.getBoolean("incognito",false))return
        if(requests.size-warming.size>=3||writer.queue.size>=5){nextPreview(100);return}
        var budget=40
        while(warming.size<2&&upcoming.isNotEmpty()){
            if(--budget==0){nextPreview(16);return}
            val e=upcoming.removeFirst()
            val k=key(e)
            if(k in requests||thumbs.get(k)!=null||attempted.get(k)!=null)continue
            val job=Picture(e,k,true)
            requests[k]=job
            warming.add(job)
            job.schedule()
        }
    }
    private fun suspendPreviews(){
        main.removeCallbacks(prepareNext)
        for(job in warming.toList()){
            if(job.targets.isEmpty()){
                upcoming.addFirst(job.entry)
                job.abandon()
            }else warming.remove(job)
        }
    }
    fun foregroundPreviews(active:Boolean){
        foreground=active
        if(active)nextPreview(100) else suspendPreviews()
    }
    fun preparePreviews(entries:List<Entry>){
        suspendPreviews()
        upcoming.clear()
        if(prefs.getBoolean("incognito",false)||!prefs.getBoolean("preload",true))return
        val video=prefs.getBoolean("0_thumb",true)
        val audio=prefs.getBoolean("1_thumb",true)
        for(e in entries)if(!PrivateStore.contains(e)&&(if(e.audio)audio else video))upcoming.addLast(e)
        nextPreview(80)
    }
    fun prioritize(parent:String,audio:Boolean){
        // Move an opened folder ahead of the rest without restarting completed work.
        val first=upcoming.filter{it.parent==parent&&it.audio==audio}
        if(first.isNotEmpty()){
            upcoming.removeAll{it.parent==parent&&it.audio==audio}
            for(e in first.asReversed())upcoming.addFirst(e)
        }
    }
    fun pauseLibrary(value:Boolean){
        if(value==paused||pictures.isShutdown)return
        synchronized(metadataGate){
            paused=value
            if(!value)metadataGate.notifyAll()
        }
        if(value){
            suspendPreviews()
            // Do not compete with the player for codec instances or storage bandwidth.
            for(job in requests.values.toList()){
                if(job.targets.isEmpty())job.abandon()
                for(v in job.targets.toList())if((v.tag as? Binding)?.library==true){
                    unbind(v)
                    deferred.add(v)
                }
            }
        }else{
            val views=deferred.toList()
            deferred.clear()
            for(v in views)if(v.isAttachedToWindow)(v.tag as? Binding)?.let{image(v,it.entry,it.library)}
            nextPreview(120)
        }
    }
    private fun key(e:Entry):String {
        val version=if(e.audio)"art:${prefs.getInt("previewEpoch",0)}" else "v9:${prefs.getInt("previewMode",0)}:${prefs.getInt("previewEpoch",0)}"
        return "$version:${e.uri}@${e.modified}:${e.bytes}"
    }
    fun forget(items:List<Entry>){
        cancelScan()
        val removed=items.mapTo(hashSetOf()){it.uri}
        upcoming.removeAll{it.uri in removed}
        val keys=items.map(::key)
        for(k in keys){requests[k]?.abandon();thumbs.remove(k);unavailable.remove(k);attempted.remove(k)}
        scanner.execute{
            runCatching{index.forget(items)}
            keys.forEach{disk.remove(it)}
        }
    }
    fun resetPreviews(clear:Boolean){
        attempted.evictAll()
        if(clear)prefs.edit().putInt("previewEpoch",prefs.getInt("previewEpoch",0)+1).apply()
        for(job in requests.values.toList())if(clear||!job.entry.audio)job.abandon()
        unavailable.evictAll()
        if(clear)thumbs.evictAll() else thumbs.snapshot().keys.filter{it.startsWith("v9:")}.forEach{thumbs.remove(it)}
        if(clear){
            // The bounded writer may be full. Drop stale writes so clear cannot be discarded.
            writer.queue.clear()
            writer.execute{disk.clear()}
        }
    }
    private val detach=object:View.OnAttachStateChangeListener{
        override fun onViewAttachedToWindow(v:View){
            val binding=v.tag as? Binding?:return
            image(v as ImageView,binding.entry,binding.library)
        }
        override fun onViewDetachedFromWindow(v:View){unbind(v as ImageView,detached=true)}
    }
    private fun unbind(v:ImageView,detached:Boolean=false){
        deferred.remove(v)
        (v.tag as? Binding)?.let{binding->
            binding.retry?.let{main.removeCallbacks(it)}
            binding.retry=null
        }
        val key=v.getTag(R.id.mediaKey) as? String?:return
        val job=requests[key]?:return
        if(job.targets.remove(v)&&job.targets.isEmpty()&&job !in warming){
            if(detached&&!paused)job.detach() else job.abandon()
        }
    }
    private inner class Picture(val entry:Entry,val key:String,library:Boolean) {
        val targets=mutableSetOf<ImageView>()
        private val mode=prefs.getInt("previewMode",0)
        // A player queue can read a library preview without adding new disk
        // entries for private queues, shared files or external intents.
        private val canReadCache=(library||entry.source.isNotEmpty())&&entry.modified>0&&entry.bytes>0&&
            !prefs.getBoolean("incognito",false)
        private val cacheable=library&&canReadCache
        private val uri=Uri.parse(entry.uri)
        private val attempts=mutableListOf<Attempt>()
        private var next=0
        private var running=0
        // List rebuilds can detach all old rows before attaching their replacements.
        private val expire=Runnable{if(targets.isEmpty())abandon()}
        fun detach(){main.postDelayed(expire,80)}
        fun attach(view:ImageView){
            if(targets.isEmpty())main.removeCallbacks(expire)
            targets.add(view)
        }
        private val readCache=Runnable{
            val image=disk.read(key)?.takeIf{entry.audio||mode!=0||it.hasPicture()}
            main.post{
                if(requests[key]===this){
                    if(image!=null)finish(image,true) else startNext()
                }
            }
        }
        // On subsequent scans, skip an existing JPEG without decoding it into
        // RAM. If a real row attached during the check, serve that row normally.
        private val checkCache=Runnable{
            val exists=runCatching{disk.contains(key)}.getOrDefault(false)
            main.post{
                if(requests[key]===this){
                    if(!exists)startNext()
                    else if(targets.isEmpty()){attempted.put(key,true);abandon()}
                    else cacheReads.execute(readCache)
                }
            }
        }
        private val warmTimeout=Runnable{
            if(targets.isEmpty())abandon()
            else if(warming.remove(this))nextPreview()
        }

        // A slow attempt can still win. Each source owns its own cancellation signal.
        private inner class Attempt(val pool:ThreadPoolExecutor,val delay:Long,
                                    val load:(CancellationSignal)->Bitmap?):Runnable{
            val signal=CancellationSignal()
            @Volatile private var done=false
            val advance=Runnable{
                if(!done&&requests[key]===this@Picture&&attempts[next-1]===this)startNext()
            }
            fun cancel(){
                main.removeCallbacks(advance)
                if(done)return
                done=true
                if(!pool.remove(this))cancellations.execute(signal::cancel)
            }
            override fun run(){
                if(done)return
                // Measure slow decodes from worker start, not time spent behind other rows.
                if(delay>0)main.postDelayed(advance,delay)
                val bitmap=runCatching{load(signal)}.getOrNull()
                done=true
                main.post{
                    if(pool===software&&!software.isShutdown){
                        main.removeCallbacks(releaseDecoder)
                        main.postDelayed(releaseDecoder,8000)
                    }
                    if(requests[key]!==this@Picture)return@post
                    running--
                    if(bitmap!=null)finish(bitmap,false)
                    // If the newest source failed, don't wait for an older stalled one.
                    else if(running==0||attempts[next-1]===this)startNext()
                }
            }
        }
        private fun startNext(){
            if(next>0)main.removeCallbacks(attempts[next-1].advance)
            if(next==attempts.size){
                if(running==0)finish(null,false)
                return
            }
            val attempt=attempts[next++]
            running++
            attempt.pool.execute(attempt)
            // A pool completely blocked in vendor code must not strand the rest of the grid.
            if(next<attempts.size)main.postDelayed(attempt.advance,2400)
        }
        fun schedule(){
            if(uri.scheme=="content"&&!entry.audio&&mode==0)
                attempts.add(Attempt(providers,180){provider(entry,uri,it)})
            val delay=if(!entry.audio)1200L else if(uri.scheme=="content")350L else 0L
            attempts.add(Attempt(if(entry.audio)artwork else pictures,delay){
                extract(entry,uri,it,mode)
            })
            if(entry.audio){
                if(uri.scheme=="content")attempts.add(Attempt(providers,0){provider(entry,uri,it)})
            }else{
                attempts.add(Attempt(software,0){signal->
                    decoder.frame(app,entry,signal,mode)?.takeIf{mode!=0||it.hasPicture()}
                })
            }
            if(this in warming)main.postDelayed(warmTimeout,9000)
            if(canReadCache)cacheReads.execute(if(this in warming)checkCache else readCache) else startNext()
        }
        fun abandon(){
            requests.remove(key)
            targets.clear()
            cacheReads.remove(readCache)
            cacheReads.remove(checkCache)
            main.removeCallbacks(warmTimeout)
            if(warming.remove(this))nextPreview()
            main.removeCallbacks(expire)
            for(i in 0 until next)attempts[i].cancel()
        }
        private fun finish(loaded:Bitmap?,cached:Boolean){
            val views=targets.toList()
            val background=this in warming&&views.isEmpty()
            if(background)attempted.put(key,true)
            abandon()
            if(loaded!=null){
                unavailable.remove(key)
                // Do not evict every visible cover when preloading a large library.
                if(!background||!cacheable)thumbs.put(key,loaded)
                if(cacheable&&!cached&&!prefs.getBoolean("incognito",false))writer.execute{
                    if(!prefs.getBoolean("incognito",false))disk.write(key,loaded)
                }
            }else if(views.isNotEmpty()){
                val repeated=views.any{(it.tag as? Binding)?.retried==true}
                unavailable.put(key,android.os.SystemClock.elapsedRealtime()+if(repeated)60000L else 2200L)
            }
            for(view in views)if(view.getTag(R.id.mediaKey)==key){
                if(loaded!=null){
                    view.setImageBitmap(loaded)
                    if(!cached&&view.isShown&&(view.tag as? Binding)?.library==true&&(view.context as? Ui)?.moves==true){
                        view.alpha=0f
                        view.animate().alpha(1f).setDuration(140).start()
                    }
                }else (view.tag as? Binding)?.let{request(view,it,key)}
            }
        }
    }
    private fun provider(e:Entry,uri:Uri,signal:CancellationSignal):Bitmap?{
        fun load(source:Uri):Bitmap?{
            signal.throwIfCanceled()
            return runCatching{resolver.loadThumbnail(source,Size(480,if(e.audio)480 else 270),signal)}
                .getOrNull()?.takeIf{e.audio||it.hasPicture()}
        }
        load(uri)?.let{return it}
        signal.throwIfCanceled()
        return LocalMediaSource.alternate(app,uri)?.let(::load)
    }
    private fun extract(e:Entry,uri:Uri,signal:CancellationSignal,mode:Int):Bitmap? {
        fun read(uri:Uri):Bitmap?=runCatching {
            signal.throwIfCanceled()
            if(e.audio){
                val cover=runCatching{EmbeddedArtwork.read(app,uri,e.ext,signal)?.let(::embeddedCover)}.getOrNull()
                if(cover!=null)return@runCatching cover
                signal.throwIfCanceled()
            }
            MediaMetadataRetriever().use { reader ->
                val opened=runCatching{
                    resolver.openAssetFileDescriptor(uri,"r",signal)?.use{
                        if(it.length>0)reader.setDataSource(it.fileDescriptor,it.startOffset,it.length)
                        else reader.setDataSource(it.fileDescriptor)
                    }
                }.getOrNull()
                signal.throwIfCanceled()
                if(opened==null)reader.setDataSource(app,uri)
                if(e.audio)return@use reader.embeddedPicture?.let(::embeddedCover)
                val ms=e.lengthMs.takeIf{it>0}?:reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:5000L
                val target=previewTime(ms,mode)*1000L
                val attempts=listOf(target to MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    target to MediaMetadataRetriever.OPTION_CLOSEST,
                    -1L to MediaMetadataRetriever.OPTION_CLOSEST_SYNC,0L to MediaMetadataRetriever.OPTION_NEXT_SYNC).distinct()
                for((time,option) in attempts){
                    signal.throwIfCanceled()
                    val frame=runCatching{reader.getScaledFrameAtTime(time,option,480,480)}.getOrNull()
                    if(frame!=null&&(mode!=0||frame.hasPicture()))return@use frame
                    frame?.recycle()
                }
                signal.throwIfCanceled()
                val width=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLongOrNull()?:0
                val height=reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLongOrNull()?:0
                if(width<=0||height<=0||width*height>2304000L)return@use null
                val raw=reader.getFrameAtTime(target,MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?:return@use null
                if(mode==0&&!raw.hasPicture()){raw.recycle();return@use null}
                val scale=480f/maxOf(raw.width,raw.height)
                if(scale>=1f)raw else Bitmap.createScaledBitmap(raw,(raw.width*scale).toInt().coerceAtLeast(1),
                    (raw.height*scale).toInt().coerceAtLeast(1),true).also{if(it!==raw)raw.recycle()}
            }
        }.getOrNull()
        signal.throwIfCanceled()
        read(uri)?.let{return it}
        signal.throwIfCanceled()
        return LocalMediaSource.alternate(app,uri)?.let(::read)
    }
    fun clearImage(view:ImageView){
        if(view.tag !is Binding)return
        unbind(view)
        view.removeOnAttachStateChangeListener(detach)
        view.tag=null
        view.setTag(R.id.mediaKey,null)
        view.animate().cancel();view.alpha=1f
        view.setImageDrawable(null)
    }
    @JvmOverloads fun image(view:ImageView,e:Entry,library:Boolean=false){
        if(pictures.isShutdown)return
        val old=view.tag as? Binding
        if(old==null)view.addOnAttachStateChangeListener(detach)
        val k=key(e)
        if(old!=null&&old.library==library&&view.getTag(R.id.mediaKey)==k){
            if(view.drawable==null&&old.retry==null&&view !in deferred&&requests[k]?.targets?.contains(view)!=true)
                request(view,old,k)
            return
        }
        unbind(view)
        if(old?.library==true){view.animate().cancel();view.alpha=1f}
        view.setTag(R.id.mediaKey,k)
        val binding=Binding(e,library)
        view.tag=binding
        request(view,binding,k)
    }
    private fun request(view:ImageView,b:Binding,k:String){
        if(pictures.isShutdown||view.tag!==b)return
        thumbs.get(k)?.let{view.setImageBitmap(it);return}
        if(view.drawable!=null)view.setImageDrawable(null)
        if(paused&&b.library){deferred.add(view);return}
        val wait=(unavailable.get(k)?:0L)-android.os.SystemClock.elapsedRealtime()
        if(wait>0){
            if(!b.retried&&b.retry==null){
                val retry=Runnable{
                    b.retry=null
                    if(view.tag===b&&view.isAttachedToWindow&&view.drawable==null){
                        b.retried=true
                        image(view,b.entry,b.library)
                    }
                }
                b.retry=retry
                main.postDelayed(retry,wait+25)
            }
            return
        }
        val job=requests.getOrPut(k){Picture(b.entry,k,b.library).also{it.schedule()}}
        job.attach(view)
    }
    fun close(){
        foreground=false;upcoming.clear()
        cancelScan();scanner.execute{index.close()};scanner.shutdown()
        requests.values.toList().forEach{it.abandon()}
        deferred.clear()
        main.removeCallbacksAndMessages(null)
        cancellations.shutdown()
        cacheReads.shutdownNow();providers.shutdownNow();artwork.shutdownNow()
        pictures.shutdownNow();writer.shutdown()
        software.queue.clear()
        software.execute{decoder.close()};software.shutdown()
        thumbs.evictAll()
    }
}
