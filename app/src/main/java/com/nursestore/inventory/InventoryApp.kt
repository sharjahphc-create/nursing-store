package com.nursestore.inventory

import android.app.Application
import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings

class InventoryApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Offline persistence (the modern replacement for setPersistenceEnabled(true)).
        Firebase.firestore.firestoreSettings = firestoreSettings {
            setLocalCacheSettings(
                persistentCacheSettings { setSizeBytes(FirebaseFirestoreSettings.CACHE_SIZE_UNLIMITED) }
            )
        }
    }
}
