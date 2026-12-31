package dev.zoop.player

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.database.sqlite.SQLiteConstraintException
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.InputFilter
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import java.util.concurrent.Executors

class CollectionsMenu(val a:MainActivity){
    private val worker=Executors.newSingleThreadExecutor()
    private val db=Playlists(a.applicationContext)
    private var generation=0
    private var secureDialog:Dialog?=null
    private var prompt:CancellationSignal?=null

    // A folder selected through DocumentsUI can also be visible through the device scan.
    // Match local paths on the same storage volume while preserving provider-specific grants.
    private fun folderPath(parent:String):String?{
        val root=parent.substringBefore('\n')
        val path=parent.substringAfter('\n',"")
        if(root.startsWith("device:"))return root.removePrefix("device:").lowercase()+":"+path
        if(!root.startsWith("content://com.android.externalstorage.documents/tree/"))return null
        val tree=android.net.Uri.decode(root.substringAfter("/tree/").substringBefore('/'))
        val directory=tree.substringAfter(':',"").substringBeforeLast('/',"")
        return tree.substringBefore(':').lowercase()+":"+listOf(directory,path).filter{it.isNotBlank()}.joinToString("/")
    }
    private fun mediaPath(e:Entry):String?{
        if(e.uri.startsWith("content://com.android.externalstorage.documents/")&&"/document/" in e.uri){
            val path=android.net.Uri.decode(e.uri.substringAfter("/document/").substringBefore('?'))
            return path.substringBefore(':').lowercase()+":"+path.substringAfter(':')
        }
        if(e.uri.startsWith("file:///storage/")){
            val path=android.net.Uri.decode(e.uri.substringAfter("file:///storage/"))
            return if(path.startsWith("emulated/0/"))"primary:"+path.removePrefix("emulated/0/")
                else path.substringBefore('/').lowercase()+":"+path.substringAfter('/')
        }
        return folderPath(e.parent)?.let{it.trimEnd('/')+(if(it.endsWith(':'))"" else "/")+e.name}
    }

    private inner class Restrictions(val key:String){
        val files=a.prefs.getStringSet(key,emptySet()).orEmpty().toHashSet()
        val folders=a.prefs.getStringSet(key+"Folders",emptySet()).orEmpty().toHashSet()
        private val paths=a.prefs.getStringSet(key+"Locations",emptySet()).orEmpty().mapNotNull{
            if('\n' in it)it.substringBefore('\n') to it.substringAfter('\n') else null
        }.toMap().toMutableMap()
        private var localFiles=paths.values.toSet()
        private var localFolders=folders.mapNotNull(::folderPath)
        fun save(){
            paths.keys.retainAll(files)
            a.allEntries().filter{it.uri in files}.forEach{entry->mediaPath(entry)?.let{paths[entry.uri]=it}}
            localFiles=paths.values.toSet()
            localFolders=folders.mapNotNull(::folderPath)
            a.prefs.edit().putStringSet(key,files.toSet()).putStringSet(key+"Folders",folders.toSet())
                .putStringSet(key+"Locations",paths.map{it.key+"\n"+it.value}.toSet()).apply()
            a.prepareThumbnails()
        }
        fun covers(e:Entry):Boolean {
            if(e.uri in files)return true
            if(localFiles.isNotEmpty()||localFolders.isNotEmpty()){
                val path=mediaPath(e)
                if(path!=null && (path in localFiles||localFolders.any{path.startsWith(it+"/")}))return true
            }
            if(folders.isEmpty())return false
            // A single-file Open intent may lack the parent stored by the library scanner.
            val parent=e.parent.ifEmpty{a.allEntries().firstOrNull{it.uri==e.uri}?.parent.orEmpty()}
            return coversParent(parent)
        }
        fun coversParent(parent:String):Boolean {
            if(parent in folders)return true
            var slash=parent.lastIndexOf('/')
            val start=parent.indexOf('\n')
            while(slash>start && slash>0){
                if(parent.substring(0,slash) in folders)return true
                slash=parent.lastIndexOf('/',slash-1)
            }
            return false
        }
    }
    private val locked=Restrictions("privateFiles")
    private val hidden=Restrictions("hiddenFiles")
    private val store=PrivateStore(a)
    private var deleting:PrivateStore.Transfer?=null
    private var restoring=emptyList<PrivateStore.Item>()
    fun visible(e:Entry)=!hidden.covers(e) && !privateEntry(e)
    fun privateEntry(e:Entry)=PrivateStore.contains(e)||locked.covers(e)
    fun aliases(items:List<Entry>):List<Entry>{
        val paths=items.mapNotNull(::mediaPath).toSet()
        return (items+a.allEntries().filter{mediaPath(it) in paths}).distinctBy{it.uri}
    }
    private fun library()=a.allEntries().filter(::visible)
    fun onStop(){
        generation++
        prompt?.cancel();prompt=null
        secureDialog?.dismiss();secureDialog=null
    }
    fun close(){
        onStop()
        worker.execute{db.close()}
        worker.shutdown()
    }
    private fun <T> io(task:Playlists.()->T,done:(T)->Unit){
        val ticket=generation
        if(worker.isShutdown)return
        worker.execute{
            val result=runCatching{db.task()}
            a.runOnUiThread{
                if(ticket!=generation || a.isDestroyed || a.isFinishing)return@runOnUiThread
                result.fold(done){
                    a.popup(when(it){
                        is SQLiteConstraintException->"Choose a different playlist name"
                        is IllegalArgumentException, is java.io.EOFException->"Invalid, unsupported or oversized file"
                        else->"Could not open or save the collection"
                    })
                }
            }
        }
    }
    fun onFileChanged(e:Entry,newUri:String?){
        for(set in listOf(hidden,locked)){
            if(set.files.remove(e.uri)){
                if(newUri!=null)set.files.add(newUri)
                set.save()
            }
        }
        io({changed(e.uri,newUri)}){}
    }
    private fun authenticate(action:()->Unit){
        val methods=Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL
        val manager=a.getSystemService(BiometricManager::class.java)
        if(manager?.canAuthenticate(methods)!=BiometricManager.BIOMETRIC_SUCCESS){
            a.popup("Set up a screen lock in Android settings to use Private")
            return
        }
        prompt?.cancel()
        val signal=CancellationSignal()
        prompt=signal
        val callback=object:BiometricPrompt.AuthenticationCallback(){
            override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                if(prompt!==signal || a.isDestroyed || a.isFinishing)return
                prompt=null
                action()
            }
            override fun onAuthenticationError(code:Int,message:CharSequence){
                if(prompt!==signal)return
                prompt=null
                if(code!=BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)a.popup(message.toString())
            }
        }
        try{
            BiometricPrompt.Builder(a).setTitle("Riffwren Private")
                .setAllowedAuthenticators(methods).build().authenticate(signal,a.mainExecutor,callback)
        }catch(_:Exception){
            prompt=null
            a.popup("Device authentication unavailable")
        }
    }
    private fun hide(items:List<Entry>,folder:String?){
        if(folder!=null)hidden.folders.add(folder) else items.forEach{hidden.files.add(it.uri)}
        hidden.save()
        if(a.session?.queue?.any{!visible(it)}==true)a.exitPlayer()
        a.showLibrary()
        a.popup("Hidden in Riffwren")
    }
    fun actions(e:Entry,folder:Boolean){
        if(folder && e.parent.isNotEmpty()){
            val items=a.allEntries().filter{it.parent==e.parent && it.audio==e.audio && visible(it)}
            choices(LibraryRules.sort(items,0,false),e.parent)
        }else batch(listOf(e))
    }
    fun batch(entries:List<Entry>)=choices(entries.filter(::visible),null)
    private fun choices(entries:List<Entry>,folder:String?){
        if(entries.isEmpty()){a.popup("No available files");return}
        val target=if(folder!=null)"folder" else if(entries.size==1)"file" else "selection"
        a.sheet(if(folder!=null)entries.first().folder else if(entries.size==1)entries.first().title else entries.size.toString()+" selected"){
            put(a.tile("Add to playlist",entries.size.toString()+" items",R.drawable.ic_listvideo){chooseList(entries.map{it.uri})})
            put(a.tile("Hide $target","Hide only in Riffwren. Other apps still see the original.",R.drawable.ic_minus){hide(entries,folder)})
            put(a.tile("Move to Private","Remove from shared storage and require device unlock",R.drawable.ic_lockkeyhole){
                val selected=if(folder==null)entries else library().filter{it.parent==folder||it.parent.startsWith(folder+"/")}
                authenticate{confirmMove(selected)}
            })
            if(folder!=null)note("Moving includes currently visible videos and audio in this folder and its subfolders. New files stay public.")
        }
    }
    private fun LinearLayout.note(text:String){put(a.label(text,14,a.palette.muted).apply{pad(12,8)})}
    private fun <T> LinearLayout.page(items:List<T>,offset:Int,go:(Int)->Unit,render:LinearLayout.(T,Int)->Unit){
        if(offset>0)put(a.tile("Previous",res=R.drawable.ic_chevronup){go((offset-30).coerceAtLeast(0))})
        val end=minOf(items.size,offset+30)
        for(i in offset until end)render(items[i],i)
        if(end<items.size)put(a.tile("Next","$end of "+items.size,R.drawable.ic_chevrondown){go(end)})
    }
    fun exclusions(offset:Int=0){
        val dirs=a.allEntries().filter{it.parent.isNotEmpty()&&!privateEntry(it)}
            .distinctBy{it.parent}.sortedBy{it.folder.lowercase()}
        a.sheet("Manage excluded folders"){
            note("Select a folder to hide it and its subfolders. Select it again to restore it.")
            put(a.tile("All hidden items","Restore unavailable folders and individual files",R.drawable.ic_folder){manage(hidden)})
            page(dirs,offset,{exclusions(it)}){entry,_->
                val excluded=entry.parent in hidden.folders
                val inherited=!excluded&&hidden.coversParent(entry.parent)
                val status=if(excluded)"Excluded" else if(inherited)"Hidden by parent" else "Visible"
                put(a.tile(entry.folder,"$status · "+entry.parent.substringAfterLast('\n'),R.drawable.ic_folder,excluded){
                    if(inherited){a.popup("Restore the parent folder first");return@tile}
                    if(excluded)hidden.folders.remove(entry.parent) else hidden.folders.add(entry.parent)
                    hidden.save()
                    if(a.session?.queue?.any{!visible(it)}==true)a.exitPlayer()
                    a.showLibrary();exclusions(offset)
                })
            }
        }
    }
    private fun manage(set:Restrictions,offset:Int=0){
        val secure=set===locked
        val all=a.allEntries()
        val entries=all.filter{set.covers(it) && (secure || !privateEntry(it))}
        val files=all.associateBy{it.uri}
        val rules=set.folders.filter{secure || !locked.coversParent(it)}.map{it to true}+
            set.files.filter{uri->secure || files[uri]?.let(::privateEntry)!=true}.map{it to false}
        a.sheet(if(secure)"Earlier locks" else "Hidden",secure){
            note("These files are hidden only in Riffwren. Other apps can still see the originals.")
            if(secure && entries.isNotEmpty()){
                put(a.tile("Move all to Private","Review ${entries.size} files",R.drawable.ic_lockkeyhole){confirmMove(entries)})
                put(a.tile("Play private files",entries.size.toString()+" items",R.drawable.ic_play){privateFiles(entries)})
            }
            if(rules.isEmpty())note("Select files or folders in the library to add them here.")
            else note(if(secure)"Tap a lock to move files or remove the lock." else "Tap an item to show it again.")
            page(rules,offset,{manage(set,it)}){(key,folder),_->
                val name=if(folder)key.substringAfterLast('\n') else files[key]?.name?:"Unavailable file"
                val type=if(folder)"Folder" else files[key]?.folder.orEmpty()
                put(a.tile(name,type,if(folder)R.drawable.ic_folder else R.drawable.ic_fileplay){
                    fun unlock(){
                        if(folder)set.folders.remove(key) else set.files.remove(key)
                        set.save()
                        a.showLibrary()
                        manage(set)
                    }
                    if(!secure)unlock() else{
                        val targets=entries.filter{if(folder)it.parent==key||it.parent.startsWith(key+"/") else it.uri==key}
                        secureSheet(name){
                            if(targets.isNotEmpty())put(a.tile("Move to Private","Review ${targets.size} files",R.drawable.ic_lockkeyhole){confirmMove(targets)})
                            put(a.tile("Remove lock","Show in Riffwren without moving",R.drawable.ic_lockkeyholeopen){unlock()})
                        }
                    }
                })
            }
        }
        if(secure)protectDialog()
    }
    private fun protectDialog(){
        secureDialog=a.dialog
        secureDialog?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        secureDialog?.setOnDismissListener{d->
            if(secureDialog===d)secureDialog=null
            if(a.dialog===d)a.dialog=null
        }
    }
    private fun privateFiles(items:List<Entry>,offset:Int=0){
        a.sheet("Play private files",true){
            page(items,offset,{privateFiles(items,it)}){entry,i->
                put(a.tile(entry.name,entry.folder,R.drawable.ic_play){a.playQueue(items,i)})
            }
        }
        protectDialog()
    }

    private fun secureSheet(title:String,body:LinearLayout.()->Unit){
        a.sheet(title,true,body)
        protectDialog()
    }
    private var working=false
    private fun <T> privateTask(title:String,task:()->T,committed:(T)->Unit={},done:(T)->Unit){
        if(working||worker.isShutdown){a.popup("Another operation is in progress");return}
        working=true
        val ticket=generation
        secureSheet(title){
            put(android.widget.ProgressBar(a),a.dp(44),a.dp(44))
            note("Keep Riffwren open. Large files may take a while to copy and verify.")
        }
        val progress=secureDialog
        worker.execute{
            val result=runCatching(task)
            a.runOnUiThread{
                working=false
                if(a.isDestroyed||a.isFinishing)return@runOnUiThread
                progress?.dismiss()
                // A completed move must also clear history and previews if the app
                // lost focus during verification. Do not reopen authenticated UI.
                result.onSuccess(committed)
                if(ticket!=generation){a.refresh();return@runOnUiThread}
                result.fold(done){a.popup("Could not finish. Check Private, storage space and folder access.")}
            }
        }
    }
    private fun LinearLayout.removalWarning(){
        val ink=if(a.light)shade("8C3707") else shade("FFD187")
        put(a.row().apply{
            background=a.round((ink and 0xffffff) or 0x18000000,15)
            pad(12,12)
            put(android.widget.ImageView(a).apply{
                setImageResource(R.drawable.ic_trianglealert);setColorFilter(ink)
            },a.dp(22),a.dp(22))
            put(a.label("Uninstalling Riffwren or clearing app data permanently deletes these files. Restore them first.",14,ink,true)
                .apply{setPaddingRelative(a.dp(10),0,0,0)},0,WRAP,1f)
        })
    }
    private fun confirmMove(entries:List<Entry>){
        if(entries.isEmpty()){a.popup("No available files");return}
        secureSheet("Move to Private?"){
            note(entries.joinToString("\n",limit=4){it.name+"  "+it.size})
            note("Riffwren will verify each copy, then remove the shared original. Allow Android’s deletion request if prompted. Other copies and backups are unaffected.")
            removalWarning()
            put(a.tile("Cancel"){})
            put(a.tile("Move to Private",if(entries.size==1)"1 file" else "${entries.size} files",R.drawable.ic_lockkeyhole){
                if(a.session?.queue?.any{item->entries.any{it.uri==item.uri}}==true)a.exitPlayer()
                privateTask("Moving to Private",{store.move(entries)},{a.onPrivateMoved(it.removed)}){transfer->
                    if(transfer.approvals.isEmpty())reportMove(transfer)
                    else try{
                        val request=MediaStore.createDeleteRequest(a.contentResolver,transfer.approvals.map{it.uri}.distinct())
                        deleting=transfer
                        a.startIntentSenderForResult(request.intentSender,84,null,0,0,0)
                    }catch(_:Exception){
                        deleting=null
                        transfer.incomplete+=transfer.approvals.size
                        reportMove(transfer)
                    }
                }
            })
        }
    }
    private fun reportMove(transfer:PrivateStore.Transfer){
        if(transfer.incomplete==0&&transfer.failed==0){
            a.popup("Moved to Private · ${transfer.removed.size}")
            return
        }
        secureSheet("Move incomplete"){
            note("${transfer.removed.size} moved to Private")
            if(transfer.incomplete>0)note("${transfer.incomplete} copied only. Originals may still appear in other apps. Allow file editing for the source folder, then use Finish move in Private.")
            if(transfer.failed>0)note("${transfer.failed} skipped. Check space and read access. No originals were removed for skipped files.")
            put(a.tile("Open Private",res=R.drawable.ic_lockkeyhole){showPrivate()})
        }
    }
    private fun showPrivate(){
        val ticket=generation
        if(worker.isShutdown)return
        worker.execute{
            val result=runCatching{store.list()}
            a.runOnUiThread{
                if(ticket!=generation||a.isDestroyed||a.isFinishing)return@runOnUiThread
                result.fold({privatePage(it,0)},{a.popup("Could not open private storage")})
            }
        }
    }
    private fun privatePage(items:List<PrivateStore.Item>,offset:Int){
        secureSheet("Private"){
            removalWarning()
            if(locked.files.isNotEmpty()||locked.folders.isNotEmpty()){
                put(a.tile("Earlier locks","Originals still visible in other apps · Review and move",R.drawable.ic_lockkeyhole){manage(locked)})
            }
            if(items.isEmpty())note("Open a file’s menu and choose Organize & privacy → Move to Private.")
            if(items.size>1)put(a.tile("Restore all","Move ${items.size} files back to a shared folder",R.drawable.ic_folderopen){pickRestore(items)})
            page(items,offset,{privatePage(items,it)}){item,index->
                val label=if(item.pending)"Copy only · Original removal unconfirmed" else item.file.size
                put(a.tile(item.file.name,label,if(item.file.audio)R.drawable.ic_music2 else R.drawable.ic_fileplay){
                    secureSheet(item.file.name){
                        if(item.pending){
                            note("Other apps may still have access to the original.")
                            put(a.tile("Finish move","Check the original again before removal",R.drawable.ic_lockkeyhole){confirmMove(listOf(item.original))})
                        }
                        put(a.tile("Play",res=R.drawable.ic_play){a.playQueue(items.map{it.file},index)})
                        put(a.tile("Restore to folder","Make available to other apps",R.drawable.ic_folderopen){pickRestore(listOf(item))})
                        put(a.tile("Delete private copy",res=R.drawable.ic_trash2){
                            secureSheet("Delete permanently?"){
                                note(item.file.name)
                                note("This deletes the private copy without using the recycle bin. It cannot be undone.")
                                put(a.tile("Cancel"){})
                                put(a.tile("Delete permanently",res=R.drawable.ic_trash2){
                                    privateTask("Deleting",{store.remove(item)}){ok->
                                        if(ok)showPrivate() else a.popup("Could not delete private copy")
                                    }
                                })
                            }
                        })
                    }
                })
            }
        }
    }
    private fun pickRestore(items:List<PrivateStore.Item>){
        restoring=items
        try{
            a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply{
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            },85)
        }catch(_:Exception){restoring=emptyList();a.popup("Folder picker unavailable")}
    }
    private fun confirmRestore(items:List<PrivateStore.Item>,tree:Uri){
        secureSheet("Restore to shared storage?"){
            val name=DocumentsContract.getTreeDocumentId(tree).substringAfterLast('/').substringAfterLast(':').ifBlank{"Selected folder"}
            note("Other apps will be able to see the files in $name. Existing names are skipped. Private copies are removed only after verification.")
            put(a.tile("Cancel"){})
            put(a.tile("Restore",if(items.size==1)items.first().file.name else "${items.size} files",R.drawable.ic_folderopen){
                privateTask("Restoring files",{store.restore(items,tree)}){done->
                    if(done.isNotEmpty()){
                        a.includeDestination(tree,done.map{it.audio}.distinct())
                        a.refresh()
                    }
                    a.popup(if(done.size==items.size)"Restored ${done.size}" else "Restored ${done.size} of ${items.size}. Check names, space and write access.")
                    showPrivate()
                }
            })
        }
    }

    fun show(){lists(0)}
    private fun lists(offset:Int){
        io({all()}){rows->
            val available=library().mapTo(hashSetOf()){it.uri}
            a.sheet("Collections"){
                put(a.tile("New playlist",res=R.drawable.ic_plus){nameList(emptyList())})
                put(a.tile("Hidden","Show hidden files and folders again",R.drawable.ic_folder){manage(hidden)})
                put(a.tile("Private","Device unlock required",R.drawable.ic_lockkeyhole){authenticate{showPrivate()}})
                put(a.tile("Import M3U","Match visible local files only",R.drawable.ic_listvideo){pick(82)})
                put(a.tile("Backup & restore","Settings, playlists, favourites and bookmarks",R.drawable.ic_settings){backups()})
                if(rows.isNotEmpty())note("Saved playlists")
                page(rows,offset,::lists){list,_->
                    put(a.tile(list.name,list.items.count{it in available}.toString()+" available",R.drawable.ic_listordered){playlist(list)})
                }
            }
        }
    }
    fun chooseList(uris:List<String>,offset:Int=0){
        io({all()}){rows->
            a.sheet("Add to playlist"){
                put(a.tile("New playlist",res=R.drawable.ic_plus){nameList(uris)})
                page(rows,offset,{chooseList(uris,it)}){list,_->
                    put(a.tile(list.name,res=R.drawable.ic_listvideo){
                        io({add(list.name,uris,false)}){a.popup("Playlist saved")}
                    })
                }
            }
        }
    }
    private fun nameList(uris:List<String>,old:Playlist?=null){
        a.sheet(if(old==null)"New playlist" else "Rename playlist"){
            val field=EditText(a).apply{
                setSingleLine()
                filters=arrayOf(InputFilter.LengthFilter(80))
                hint="Playlist name";setHintTextColor(a.palette.muted);setTextColor(a.palette.ink)
                setText(old?.name.orEmpty());selectAll()
            }
            put(field)
            put(a.tile("Save",res=R.drawable.ic_check){}.apply{
                click{
                    val name=field.text.toString().trim()
                    if(!goodName(name))field.error="Enter a valid name"
                    else{
                        a.dialog?.dismiss()
                        io({if(old==null)add(name,uris,true) else rename(old.id,name)}){this@CollectionsMenu.show()}
                    }
                }
            })
        }
    }
    private fun playlist(list:Playlist,offset:Int=0){
        val files=library().associateBy{it.uri}
        val items=list.items.mapNotNull(files::get)
        val start=offset.coerceAtMost((items.lastIndex.coerceAtLeast(0)/30)*30)
        a.sheet(list.name){
            if(items.isNotEmpty()){
                put(a.tile("Play all",items.size.toString()+" available",R.drawable.ic_play){a.playQueue(items,0)})
                put(a.tile("Export M3U","Includes visible file names and Android content URIs",R.drawable.ic_listvideo){
                    exporting=list.id
                    pick(83)
                })
            }else note("Use a file or folder menu to add items.")
            put(a.tile("Rename playlist",res=R.drawable.ic_pencil){nameList(emptyList(),list)})
            put(a.tile("Delete playlist",res=R.drawable.ic_trash2){
                a.sheet("Delete playlist?"){
                    put(a.tile("Delete","Original files will stay in place",R.drawable.ic_trash2){
                        io({delete(list.id)}){this@CollectionsMenu.show()}
                    })
                    put(a.tile("Cancel"){playlist(list,start)})
                }
            })
            if(items.size<list.items.size)note("Hidden and unavailable files are skipped.")
            page(items,start,{playlist(list,it)}){e,i->
                put(a.row().apply{
                    put(a.tile(e.name,e.folder,R.drawable.ic_play){a.playQueue(items,i)},0,WRAP,1f)
                    put(a.glyph(R.drawable.ic_ellipsisvertical,"Edit "+e.name){edit(list,items,i)},a.dp(48),a.dp(48))
                })
            }
        }
    }
    private fun edit(list:Playlist,items:List<Entry>,index:Int){
        val uri=items[index].uri
        fun change(target:Int?){
            val next=list.items.toMutableList()
            val position=next.indexOf(uri)
            if(target==null)next.removeAt(position)
            else java.util.Collections.swap(next,position,next.indexOf(items[target].uri))
            io({replace(list.id,next)}){playlist(list.copy(items=next),((target?:index)/30)*30)}
        }
        a.sheet(items[index].name){
            if(index>0)put(a.tile("Move up",res=R.drawable.ic_chevronup){change(index-1)})
            if(index<items.lastIndex)put(a.tile("Move down",res=R.drawable.ic_chevrondown){change(index+1)})
            put(a.tile("Remove from playlist",res=R.drawable.ic_minus){change(null)})
        }
    }
    private var exporting:Long?=null
    private fun backups(){
        a.sheet("Backup & restore"){
            note("Includes preferences, playlist names, favourites and bookmarks. Only visible library files are matched, using their Android content identifiers.")
            note("No media, wallpaper, history, hidden or private files, or access permissions. Reconnect the same sources and finish scanning before restoring.")
            put(a.tile("Save backup","Riffwren file · up to 4 MB",R.drawable.ic_bookmark){pick(80)})
            put(a.tile("Restore backup","Review before applying",R.drawable.ic_refreshcw){pick(81)})
        }
    }
    private fun pick(code:Int){
        val create=code==80 || code==83
        val intent=Intent(if(create)Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type=when(code){
            80->"application/octet-stream"
            83->"audio/x-mpegurl"
            else->"*/*"
        }
        if(create)intent.putExtra(Intent.EXTRA_TITLE,if(code==80)"Riffwren.zoop" else "Playlist.m3u")
        try{a.startActivityForResult(intent,code)}catch(_:Exception){a.popup("Document picker unavailable")}
    }
    private fun read(uri:Uri)=requireNotNull(a.contentResolver.openInputStream(uri)).use{
        it.readNBytes(LibraryBackup.LIMIT+1)
    }
    private fun write(uri:Uri,bytes:ByteArray){
        requireNotNull(a.contentResolver.openOutputStream(uri,"wt")).use{it.write(bytes)}
    }
    fun result(code:Int,result:Int,data:Intent?):Boolean{
        if(code==84){
            val transfer=deleting
            deleting=null
            if(transfer==null){a.popup("Check Private for any unfinished moves");a.refresh();return true}
            if(result==Activity.RESULT_OK){
                privateTask("Finishing move",{store.approved(transfer.approvals)},a::onPrivateMoved){moved->
                    transfer.removed.addAll(moved)
                    transfer.incomplete+=transfer.approvals.size-moved.size
                    reportMove(transfer)
                }
            }else{
                transfer.incomplete+=transfer.approvals.size
                reportMove(transfer)
            }
            return true
        }
        if(code==85){
            val items=restoring
            restoring=emptyList()
            val tree=data?.data
            if(result==Activity.RESULT_OK && tree!=null && tree.scheme=="content"&&DocumentsContract.isTreeUri(tree)&&items.isNotEmpty()){
                authenticate{confirmRestore(items,tree)}
            }else a.popup("No files restored")
            return true
        }
        if(code !in 80..83)return false
        val uri=data?.data
        if(result!=Activity.RESULT_OK || uri==null || uri.scheme!="content")return true
        val files=library()
        when(code){
            80->io({write(uri,LibraryBackup.encode(files,a.prefs.all,all()))}){a.popup("Backup saved")}
            81->io({LibraryBackup.decode(read(uri),files)},::review)
            82->io({LibraryBackup.readM3u(read(uri),files)}){(matched,skipped)->
                if(matched.isEmpty())a.popup("No matching files in your visible library")
                else a.sheet("Import M3U"){
                    put(a.tile("Save to playlist",matched.size.toString()+" matched · $skipped skipped",R.drawable.ic_listvideo){
                        chooseList(matched)
                    })
                }
            }
            83->{
                val id=exporting
                exporting=null
                io({
                    val available=files.associateBy{it.uri}
                    val entries=all().first{it.id==id}.items.mapNotNull(available::get)
                    require(entries.isNotEmpty())
                    write(uri,LibraryBackup.m3u(entries))
                }){a.popup("M3U saved")}
            }
        }
        return true
    }
    private fun review(backup:Restored){
        a.sheet("Restore backup?"){
            note(backup.settings.size.toString()+" settings · "+backup.lists.size+" playlists · "+
                backup.favourites.size+" favourites · "+backup.bookmarks.size+" bookmarked files")
            if(backup.missing>0)note(backup.missing.toString()+" unmatched references will be skipped. Cancel to reconnect or rescan folders first.")
            note("Included settings will replace current values. Playlists with the same name, favourites and bookmarks will be merged.")
            put(a.tile("Restore",res=R.drawable.ic_check){
                io({
                    merge(backup.lists)
                    val edit=a.prefs.edit()
                    backup.settings.forEach{(k,v)->
                        when(v){
                            is Boolean->edit.putBoolean(k,v)
                            is Int->edit.putInt(k,v)
                            is String->edit.putString(k,v)
                        }
                    }
                    backup.favourites.forEach{edit.putBoolean("fav:"+it,true)}
                    backup.bookmarks.forEach{(uri,marks)->
                        val key="marks:"+uri
                        edit.putStringSet(key,a.prefs.getStringSet(key,emptySet()).orEmpty()+marks)
                    }
                    check(edit.commit())
                }){
                    a.showLibrary();a.refresh();a.popup("Backup restored")
                }
            })
            put(a.tile("Cancel"){})
        }
    }
}
