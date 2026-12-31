@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.zoop.player

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import java.io.IOException

/** Keep the original library ID. Retry only the equivalent URI supplied by Android. */
internal object LocalMediaSource {
    fun alternate(app:Context,uri:Uri):Uri?{
        if(uri.scheme!="content")return null
        return runCatching{
            when(uri.authority){
                "com.android.externalstorage.documents","com.android.providers.media.documents"->MediaStore.getMediaUri(app,uri)
                MediaStore.AUTHORITY->MediaStore.getDocumentUri(app,uri)
                else->null
            }
        }.getOrNull()?.takeIf{it!=uri}
    }
    fun factory(app:Context):DataSource.Factory{
        val sources=DefaultDataSource.Factory(app)
        return DataSource.Factory{
            val source=sources.createDataSource()
            object:DataSource by source{
                override fun open(spec:DataSpec):Long{
                    try{return source.open(spec)}
                    catch(error:Exception){
                        if(error !is IOException&&error !is SecurityException)throw error
                        val alt=alternate(app,spec.uri)?:throw error
                        runCatching{source.close()}
                        return source.open(spec.withUri(alt))
                    }
                }
            }
        }
    }
}
