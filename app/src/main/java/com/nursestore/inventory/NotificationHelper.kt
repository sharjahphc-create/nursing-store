package com.nursestore.inventory

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object NotificationHelper {
    const val CHANNEL_STOCK_MOVEMENTS = "stock_movements_channel"
    const val CHANNEL_CLINIC_ALERTS = "clinic_alerts_channel"
    const val CHANNEL_EXPIRY_ALERTS = "expiry_alerts_channel"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val stockChannel = NotificationChannel(
            CHANNEL_STOCK_MOVEMENTS,
            "Admin Stock Activity",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alerts clinic Admins when staff add, take out, or dispose of stock."
        }

        val clinicChannel = NotificationChannel(
            CHANNEL_CLINIC_ALERTS,
            "Clinic & Inventory Alerts",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Notifies clinic users if an Admin deletes a clinic's inventory database."
        }

        val expiryChannel = NotificationChannel(
            CHANNEL_EXPIRY_ALERTS,
            context.getString(R.string.expiry_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.expiry_channel_description)
        }

        manager.createNotificationChannel(stockChannel)
        manager.createNotificationChannel(clinicChannel)
        manager.createNotificationChannel(expiryChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return runtimeGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun notifyStockMovement(
        context: Context,
        clinicName: String,
        tx: StockTransaction,
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val isIn = tx.type == TxType.IN
        val isDisposed = tx.type == TxType.DISPOSED
        val actionVerb = when {
            isIn -> "added"
            isDisposed -> "disposed"
            else -> "took"
        }
        val direction = when {
            isIn -> "Stock IN (+)"
            isDisposed -> "Expired Disposed (\u2212)"
            else -> "Stock OUT (\u2212)"
        }
        val title = if (clinicName.isNotBlank()) "$clinicName · $direction" else direction
        val targetSuffix = tx.wardOrSupplier.trim().takeIf { it.isNotEmpty() }?.let {
            when {
                isIn -> " from $it"
                isDisposed -> " ($it)"
                else -> " for $it"
            }
        }.orEmpty()
        val body = "${tx.staffName.ifBlank { "Staff" }} $actionVerb ${tx.quantity} × ${tx.itemName}$targetSuffix"

        postNotification(
            context = context,
            channelId = CHANNEL_STOCK_MOVEMENTS,
            notificationId = ("tx_${tx.clinicId}_${tx.id}").hashCode(),
            title = title,
            body = body,
        )
    }

    fun notifyClinicDeleted(
        context: Context,
        alert: ClinicAlert,
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val title = "Inventory Deleted · ${alert.clinicName}"
        val itemsLabel = if (alert.itemCount == 1) "1 item" else "${alert.itemCount} items"
        val body = "${alert.actorDisplay} deleted ${alert.clinicName}'s inventory database ($itemsLabel)."

        postNotification(
            context = context,
            channelId = CHANNEL_CLINIC_ALERTS,
            notificationId = ("alert_${alert.id}").hashCode(),
            title = title,
            body = body,
        )
    }

    fun notifyExpiry(
        context: Context,
        clinicName: String,
        soonCount: Int,
        expiredCount: Int,
        windowDays: Int,
    ) {
        if (soonCount <= 0 && expiredCount <= 0) return
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val cleanClinic = clinicName.trim()
        val title = if (cleanClinic.isNotEmpty()) {
            context.getString(R.string.expiry_notification_title_with_clinic, cleanClinic)
        } else {
            context.getString(R.string.expiry_reminder_title)
        }

        val expiredPart = if (expiredCount > 0) {
            context.getString(R.string.expiry_notification_expired_part, expiredCount)
        } else {
            ""
        }
        val soonPart = if (soonCount > 0) {
            context.resources.getQuantityString(
                R.plurals.expiry_notification_soon_part,
                soonCount,
                soonCount,
                windowDays,
            )
        } else {
            ""
        }
        val body = when {
            expiredPart.isNotEmpty() && soonPart.isNotEmpty() ->
                context.getString(R.string.expiry_notification_combined, expiredPart, soonPart)
            expiredPart.isNotEmpty() -> expiredPart
            else -> soonPart
        }

        postNotification(
            context = context,
            channelId = CHANNEL_EXPIRY_ALERTS,
            notificationId = ("expiry_${cleanClinic.lowercase()}").hashCode(),
            title = title,
            body = body,
        )
    }

    private fun postNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        body: String,
    ) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }
    }
}
