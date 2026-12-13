package com.nickbevers.iglomusic

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryConnection
import java.io.File
import kotlinx.coroutines.runBlocking

class IsolatedTestRunner : AndroidJUnitRunner() {
    override fun newApplication(loader: ClassLoader, className: String, context: Context): Application =
        super.newApplication(loader, IsolatedTestApplication::class.java.name, context)
}

class IsolatedTestApplication : IgloMusicApplication() {
    override val offlineDatabaseName: String? get() = null

    override fun getFilesDir(): File = File(cacheDir, "instrumentation/files").apply { mkdirs() }

    override fun getNoBackupFilesDir(): File = File(cacheDir, "instrumentation/no-backup").apply { mkdirs() }

    override fun getDatabasePath(name: String): File =
        File(File(cacheDir, "instrumentation/databases").apply { mkdirs() }, name)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        super.getSharedPreferences("instrumentation.$name", mode)
}


internal inline fun withTestLibraryConnection(address: LibraryAddress, test: () -> Unit) {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    check(app is IsolatedTestApplication)
    val settings = app.getSharedPreferences("library_connection", Context.MODE_PRIVATE)
    val recents = app.getSharedPreferences("recent_searches", Context.MODE_PRIVATE)
    settings.edit(commit = true) { clear() }
    recents.edit(commit = true) { clear() }
    try {
        runBlocking { LibraryConnection(app).save(address, null) }
        test()
    } finally {
        settings.edit(commit = true) { clear() }
        recents.edit(commit = true) { clear() }
    }
}
