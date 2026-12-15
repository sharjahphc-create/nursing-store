package com.nursestore.inventory

import android.app.Application
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings

class InventoryApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        // Offline persistence (the modern replacement for setPersistenceEnabled(true)).
        FirebaseFirestore.getInstance(getString(R.string.firestore_database_id)).firestoreSettings = firestoreSettings {
            setLocalCacheSettings(
                persistentCacheSettings { setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED) }
            )
        }
        ExpiryReminderScheduler.syncSchedule(this)
    }
}
