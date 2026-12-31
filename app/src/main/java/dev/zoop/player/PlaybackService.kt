package dev.zoop.player

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.util.Rational
import java.lang.ref.WeakReference

/** Only the active in-process player receives explicit PiP and notification actions. */
class PlaybackActions:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        active.get()?.remote(intent.action ?: return)
    }
    companion object {
        internal var active=WeakReference<Watch>(null)
        private fun action(c:Context,name:String)=PendingIntent.getBroadcast(c,0,
            Intent(c,PlaybackActions::class.java).setAction(name),PendingIntent.FLAG_IMMUTABLE)
        fun pip(c:Context,aspect:Float,playing:Boolean):PictureInPictureParams {
            fun button(drawable:Int,key:String,label:String)=RemoteAction(
                Icon.createWithResource(c,drawable),label,label,action(c,key))
            val skip=(c as? Ui)?.skipSeconds?:10
            val buttons=listOf(button(R.drawable.ic_skipback,"rewind","Back $skip seconds"),
                if(playing)button(R.drawable.ic_pause,"pause","Pause")else button(R.drawable.ic_play,"play","Play"),
                button(R.drawable.ic_skipforward,"forward","Forward $skip seconds"))
            return PictureInPictureParams.Builder()
                .setAspectRatio(Rational((aspect.coerceIn(.45f,2.2f)*1000).toInt(),1000))
                .setActions(buttons).build()
        }
        fun notificationButton(c:Context,id:Int,name:String,label:String)=
            Notification.Action.Builder(Icon.createWithResource(c,id),label,action(c,name)).build()
    }
}

/** The activity retains its queue, surface and player. The service owns the system session
 * and grants foreground status only while the user has enabled background playback. */
class PlaybackService:Service(){
    private lateinit var session:MediaSession
    private lateinit var open:PendingIntent
    private val manager by lazy{getSystemService(NotificationManager::class.java)}
    private var previous:Pair<String,Boolean>?=null
    private var metadata:Triple<String,String,Long>?=null
    // Media3 owns its local wake lock. Native playback has its own lifecycle.
    private val nativeWake by lazy{
        getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"Riffwren:compat")
            .apply{setReferenceCounted(false)}
    }
    private var nativeActive=false
    private fun nativePlayback(active:Boolean){
        if(active==nativeActive)return
        if(active)nativeWake.acquire() else if(nativeWake.isHeld)nativeWake.release()
        nativeActive=active
    }
    private val owner get()=PlaybackActions.active.get()?.takeIf{it.isBackgroundActive()}
    override fun onBind(intent:Intent):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Playback",NotificationManager.IMPORTANCE_LOW))
        open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE)
        session=MediaSession(this,"Riffwren").apply{
            setSessionActivity(open)
            setCallback(object:MediaSession.Callback(){
                override fun onPlay(){owner?.remote("play")}
                override fun onPause(){owner?.remote("pause")}
                override fun onSkipToNext(){owner?.remote("next")}
                override fun onSkipToPrevious(){owner?.remote("previous")}
                override fun onRewind(){owner?.remote("rewind")}
                override fun onFastForward(){owner?.remote("forward")}
                override fun onSeekTo(pos:Long){owner?.seek(pos)}
                override fun onStop(){owner?.remote("stop")}
            })
        }
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        val w=owner
        try{
            startForeground(ID,notification(w),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            if(w==null)stopSelf(startId) else {
                instance=this
                session.isActive=true
                refresh(w)
            }
        }catch(_:RuntimeException){
            w?.backgroundFailed()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
    private fun notification(w:Watch?):Notification{
        val playing=w?.wantsPlay==true
        val title=w?.now?.title?:"Riffwren"
        previous=title to playing
        fun button(id:Int,key:String,label:String)=PlaybackActions.notificationButton(this,id,key,label)
        return Notification.Builder(this,CHANNEL).setContentTitle(title).setSmallIcon(R.drawable.riffwren_notification)
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(playing)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0,1,2))
            .addAction(button(R.drawable.ic_skipback,"previous","Previous"))
            .addAction(if(playing)button(R.drawable.ic_pause,"pause","Pause")else button(R.drawable.ic_play,"play","Play"))
            .addAction(button(R.drawable.ic_skipforward,"next","Next"))
            .addAction(button(R.drawable.ic_x,"stop","Close")).build()
    }
    // Android 13+ exempts notifications attached to an active MediaSession.
    @android.annotation.SuppressLint("NotificationPermission")
    fun refresh(w:Watch){
        if(w!==owner)return
        nativePlayback(w.usesCompatibility&&w.wantsPlay)
        val details=Triple(if(w.now.audio)w.musicTitle else w.now.title,if(w.now.audio)w.musicArtist else "",w.duration)
        if(metadata!=details){
            metadata=details
            session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,details.first)
                .putString(MediaMetadata.METADATA_KEY_ARTIST,details.second)
                .putLong(MediaMetadata.METADATA_KEY_DURATION,details.third).build())
        }
        val actions=PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        val state=when{
            w.isPlaying->PlaybackState.STATE_PLAYING
            w.wantsPlay->PlaybackState.STATE_BUFFERING
            else->PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(PlaybackState.Builder().setActions(actions)
            .setState(state,w.position,if(w.isPlaying)w.effectiveRate else 0f).build())
        if(previous!=(w.now.title to w.wantsPlay))manager.notify(ID,notification(w))
    }
    override fun onDestroy(){
        if(instance===this)instance=null
        nativePlayback(false)
        session.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    companion object {
        private const val CHANNEL="playback"
        private const val ID=28
        internal var instance:PlaybackService?=null
            private set
    }
}
