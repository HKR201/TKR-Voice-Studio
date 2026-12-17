package com.tkr.voicestudio

import android.app.Application
import com.tkr.voicestudio.core.security.SecureVault
import com.tkr.voicestudio.data.local.StudioSettingsStore
import com.tkr.voicestudio.data.local.db.TkrVoiceDatabase
import com.tkr.voicestudio.data.repository.ProjectRepository
import com.tkr.voicestudio.data.storage.ProjectStorageManager

class TkrVoiceStudioApp : Application() {

    lateinit var storageManager: ProjectStorageManager
        private set

    lateinit var secureVault: SecureVault
        private set

    lateinit var settingsStore: StudioSettingsStore
        private set

    lateinit var database: TkrVoiceDatabase
        private set

    lateinit var projectRepository: ProjectRepository
        private set

    override fun onCreate() {
        super.onCreate()
        storageManager = ProjectStorageManager(this)
        secureVault = SecureVault(this)
        settingsStore = StudioSettingsStore(this)
        database = TkrVoiceDatabase.getInstance(this)
        projectRepository = ProjectRepository(
            db = database,
            storage = storageManager,
            settingsStore = settingsStore
        )
    }
}
