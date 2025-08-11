package com.example.measuredatacompose

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.concurrent.futures.await
import androidx.health.services.client.ExerciseClient
import androidx.health.services.client.HealthServices
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.clearUpdateCallback
import androidx.health.services.client.data.*
import androidx.health.services.client.endExercise
import androidx.health.services.client.startExercise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ExerciseForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "exercise_channel"
        private const val NOTIF_ID = 1001
        private const val ACTION_START = "com.example.measuredatacompose.action.START"
        private const val ACTION_STOP  = "com.example.measuredatacompose.action.STOP"
        private const val TAG = "Measure Data Sample"

        fun start(context: Context) {
            val i = Intent(context, ExerciseForegroundService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun stop(context: Context) {
            val i = Intent(context, ExerciseForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(i)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var exerciseClient: ExerciseClient? = null
    private var exerciseCallback: ExerciseUpdateCallback? = null
    private var isStarted = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIF_ID, buildNotification("Streaming heart rate…"))
        exerciseClient = HealthServices.getClient(this).exerciseClient
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (!isStarted) {
                isStarted = true
                serviceScope.launch { startExerciseInternal() }
            }
            ACTION_STOP -> {
                serviceScope.launch { stopExerciseInternal() }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.launch { stopExerciseInternal() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(text: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Exercise in progress")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val chan = NotificationChannel(
                CHANNEL_ID, "Exercise", NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(chan)
        }
    }

    private suspend fun startExerciseInternal() {
        // choose a sensible exercise type that supports HR
        val caps = exerciseClient!!.getCapabilitiesAsync().await()
        val preferred = listOf(
            ExerciseType.RUNNING, ExerciseType.WALKING,
        )
        val chosen = preferred.firstOrNull { t ->
            DataType.HEART_RATE_BPM in caps.getExerciseTypeCapabilities(t).supportedDataTypes
        } ?: caps.supportedExerciseTypes.first { t ->
            DataType.HEART_RATE_BPM in caps.getExerciseTypeCapabilities(t).supportedDataTypes
        }
        Log.d(TAG, "Chosen exercise type for HR = $chosen")

        // register callback (full interface)
        if (exerciseCallback == null) {
            exerciseCallback = object : ExerciseUpdateCallback {
                private val requested = setOf(DataType.HEART_RATE_BPM)

                override fun onRegistered() {
                    Log.d(TAG, "ExerciseUpdateCallback registered")
                }

                override fun onRegistrationFailed(throwable: Throwable) {
                    Log.e(TAG, "ExerciseUpdateCallback failed to register", throwable)
                }

                override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) {
                    // no-op
                }

                override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
                    val hrPoints = update.latestMetrics.getData(DataType.HEART_RATE_BPM)
                    val bpm = hrPoints.lastOrNull()?.value
                    Log.d(TAG, "HR: $bpm bpm (points=${hrPoints.size})")
                }

                override fun onAvailabilityChanged(
                    dataType: DataType<*, *>,
                    availability: Availability
                ) {
                    if (dataType in requested) {
                        Log.d(TAG, "Availability $dataType = $availability")
                    }
                }
            }
        }
        exerciseClient!!.setUpdateCallback(exerciseCallback!!)

        val config = ExerciseConfig.Builder(chosen)
            .setDataTypes(setOf(DataType.HEART_RATE_BPM))
            .build()

        exerciseClient!!.startExercise(config)
        Log.d(TAG, "Exercise started (service)")
    }

    private suspend fun stopExerciseInternal() {
        try {
            exerciseClient?.endExercise()
        } catch (_: Throwable) { /* ignore if not running */ }
        exerciseCallback?.let { cb -> exerciseClient?.clearUpdateCallback(cb) }
        exerciseCallback = null
        Log.d(TAG, "Exercise stopped (service)")
    }
}
