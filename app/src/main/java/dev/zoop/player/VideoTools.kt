package dev.zoop.player

import android.graphics.*
import android.net.Uri
import android.view.TextureView

class VideoTools(private val a:MainActivity){
    private var current=""
    private var rotation=0
    private var mirror=false
    private var brightness=100
    private var contrast=100
    private var saturation=100
    val needsTexture get()=rotation!=0||mirror||brightness!=100||contrast!=100||saturation!=100
    fun toggleMirror(screen:TextureView,e:Entry){mirror=!mirror;apply(screen,e)}
    fun apply(screen:TextureView,e:Entry){
        if(current!=e.uri){
            current=e.uri
            rotation=0;mirror=false;brightness=100;contrast=100;saturation=100
        }
        screen.rotation=rotation.toFloat()
        screen.scaleX=if(mirror)-1f else 1f
        if(brightness==100&&contrast==100&&saturation==100){screen.setRenderEffect(null);return}
        val c=contrast/100f
        val offset=128*(1-c)+brightness-100
        val matrix=ColorMatrix().apply{
            setSaturation(saturation/100f)
            postConcat(ColorMatrix(floatArrayOf(c,0f,0f,0f,offset,0f,c,0f,0f,offset,0f,0f,c,0f,offset,0f,0f,0f,1f,0f)))
        }
        screen.setRenderEffect(RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix)))
    }
    fun show(w:Watch,screen:TextureView){
        val entry=w.now
        a.sheet("Video tools"){
            put(a.tile("Chapters",res=R.drawable.ic_listordered){chapters(w)})
            put(a.tile("Rotate 90°","$rotation°",R.drawable.ic_rotatecw){
                rotation=(rotation+90)%360;apply(screen,entry);w.refreshOutput();w.relayout();show(w,screen)
            })
            put(a.tile("Mirror",selected=mirror){toggleMirror(screen,entry);w.refreshOutput();show(w,screen)})
            for((title,old) in listOf("Brightness" to brightness,"Contrast" to contrast,"Saturation" to saturation)){
                val label=a.label(title+" · "+old+"%").apply{pad(12,4)}
                put(label)
                put(a.slider(old,200){v->
                    if(w.now.uri==entry.uri){
                        when(title){"Brightness"->brightness=v;"Contrast"->contrast=v;else->saturation=v}
                        label.text=title+" · "+v+"%";apply(screen,entry);w.refreshOutput()
                    }
                })
            }
            put(a.tile("Reset picture"){current="";apply(screen,w.now);w.refreshOutput();w.relayout()})
        }
    }
    private fun chapters(w:Watch){
        val uri=w.now.uri
        a.popup("Reading chapters…")
        Thread{
            val entries=runCatching{Chapters.read(a.applicationContext,Uri.parse(uri))}.getOrDefault(emptyList())
            a.runOnUiThread{
                if(a.session!==w||w.now.uri!=uri||a.isDestroyed)return@runOnUiThread
                if(entries.isEmpty()){a.popup("No readable chapters in this file");return@runOnUiThread}
                val active=entries.indexOfLast{it.first<=w.position}
                a.sheet("Chapters"){
                    if(active>0)put(a.tile("Previous chapter",res=R.drawable.ic_skipback){w.seek(entries[active-1].first)})
                    if(active<entries.lastIndex)put(a.tile("Next chapter",res=R.drawable.ic_skipforward){w.seek(entries[active+1].first)})
                    entries.take(300).forEachIndexed{i,(ms,name)->put(a.tile(name,LibraryRules.clock(ms),selected=i==active){w.seek(ms)})}
                }
            }
        }.start()
    }
}
