package io.manatsu.mockmap

import android.app.Application
import org.osmdroid.config.Configuration
import java.io.File

/**
 * 全局只做一件事：把 osmdroid 的瓦片缓存锁在应用私有目录里。
 * 这样卸载时系统会连同缓存一起删掉，不会在 /sdcard 留下任何目录。
 */
class MockMapApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val config = Configuration.getInstance()
        config.load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        config.userAgentValue = "$packageName (MockMap; +https://github.com/manatsu525/tttt)"
        val base = File(filesDir, "osmdroid")
        if (!base.exists()) base.mkdirs()
        config.osmdroidBasePath = base
        config.osmdroidTileCache = File(base, "tiles")
    }
}
