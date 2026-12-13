package com.nickbevers.iglomusic

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.runner.AndroidJUnitRunner
import java.io.File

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
