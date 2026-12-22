package org.khylo.tv.core

import android.app.Application
import android.content.Context
import android.os.Build
import org.khylo.tv.core.telemetry.TelemetryService
import java.io.File

class KhyloApplication : Application() {
	override fun attachBaseContext(base: Context?) {
		super.attachBaseContext(base)
		TelemetryService.init(this)
	}

	override fun onCreate() {
		super.onCreate()
		forgetOldBookReader()
	}

	/**
	 * Earlier versions had a book reader. It's gone (books are read on a phone, tablet or the web),
	 * so the books it saved on the TV and the reading places it remembered are deleted.
	 */
	private fun forgetOldBookReader() = Thread {
		runCatching { File(cacheDir, "books").deleteRecursively() }
		runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) deleteSharedPreferences("khylo_reader") }
	}.apply { priority = Thread.MIN_PRIORITY }.start()
}
