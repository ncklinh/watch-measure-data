/*
 * Copyright 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.example.measuredatacompose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.concurrent.futures.await
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.lifecycle.lifecycleScope
import com.example.measuredatacompose.presentation.MeasureDataApp
import kotlinx.coroutines.launch


import androidx.health.services.client.ExerciseClient
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.clearUpdateCallback
import androidx.health.services.client.data.*
import androidx.health.services.client.endExercise
import androidx.health.services.client.startExercise
import androidx.wear.compose.material3.Text

class MainActivity : ComponentActivity() {
//    private var measureClient: MeasureClient? = null
//    private var heartRateCallback: MeasureCallback? = null

//    fun startHr() {
//        measureClient = HealthServices.getClient(this).measureClient
//        val future = measureClient!!.getCapabilitiesAsync()
//
//        lifecycleScope.launch {
//            val caps = measureClient!!.getCapabilities()   // or: measureClient!!.getCapabilities()
//            val supported = DataType.HEART_RATE_BPM in caps.supportedDataTypesMeasure
//            android.util.Log.d(TAG, "Capabilities: HEART_RATE_BPM supported = $supported")
//        }
//
//        heartRateCallback = object : MeasureCallback {
//            override fun onAvailabilityChanged(
//                dataType: DeltaDataType<*, *>,
//                availability: Availability
//            ) {
//                // Optional: handle availability (e.g., DataTypeAvailability.AVAILABLE / UNAVAILABLE)
//                Log.d(TAG, "Availability for $dataType = $availability")
//            }
//
//            override fun onDataReceived(data: DataPointContainer) {
//                val hrPoints = data.getData(DataType.HEART_RATE_BPM)
//                val latest = hrPoints.lastOrNull()?.value
//                Log.d(TAG, "HR sample: $latest bpm (points=${hrPoints.size})")
//                // TODO: update your UI state with `latest`
//            }
//        }
//
//        // IMPORTANT: register for a SINGLE data type (not a Set)
//        measureClient!!.registerMeasureCallback(
//            DataType.HEART_RATE_BPM,
//            heartRateCallback!!
//        )
//    }
//
//    fun stopHr() {
//        heartRateCallback?.let { cb ->
//            measureClient?.unregisterMeasureCallbackAsync(DataType.HEART_RATE_BPM, cb)
//        }
//    }

    private val hrBpm = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)
    private val isMeasuring = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var exerciseClient: ExerciseClient? = null
    private var exerciseCallback: ExerciseUpdateCallback? = null

    suspend fun startHeartRateExercise(context: Context) {
        exerciseClient = HealthServices.getClient(context).exerciseClient

        // 1) Get capabilities & pick an exercise type that supports HEART_RATE_BPM on this device
        val caps = exerciseClient!!.getCapabilitiesAsync().await() // ListenableFuture -> await
        // Find the first exercise type that supports HR
        val chosenType = caps.supportedExerciseTypes.firstOrNull { type ->
            val typeCaps = caps.getExerciseTypeCapabilities(type)
            DataType.HEART_RATE_BPM in typeCaps.supportedDataTypes
        } ?: run {
            Log.w(TAG, "No exercise type supports HEART_RATE_BPM on this device.")
            return
        }
        Log.d(TAG, "Chosen exercise type for HR = $chosenType")

        // 2) Build config with Builder (avoids constructor mismatch)
        val config = ExerciseConfig.Builder(chosenType)
            .setDataTypes(setOf(DataType.HEART_RATE_BPM))
//            .setAutoPauseAndResumeEnabled(false)
//            .setGpsEnabled(false) // not needed for HR
            .build()

        // 3) Register callback (note: API includes onRegistered/onRegistrationFailed)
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
                    // no-op for now
                }

                override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
                    // Pull latest HR samples from the update's metric container
                    val hrPoints = update.latestMetrics.getData(DataType.HEART_RATE_BPM)
                    val bpm = hrPoints.lastOrNull()?.value
                    Log.d(TAG, "HR: $bpm bpm (points=${hrPoints.size})")
                    // Update your Compose state
                    hrBpm.value = bpm?.toInt()
                }

                override fun onAvailabilityChanged(
                    dataType: androidx.health.services.client.data.DataType<*, *>,
                    availability: Availability
                ) {
                    // Only log availability for data types we requested
                    if (dataType in requested) {
                        Log.d(TAG, "Availability $dataType = $availability")
                    }
                }
            }

        }
        exerciseClient!!.setUpdateCallback(exerciseCallback!!)

        // 4) Start exercise
        exerciseClient!!.startExercise(config)
        Log.d(TAG, "Exercise started")
    }

    suspend fun stopHeartRateExercise() {
        try {
            exerciseClient?.endExercise()
        } finally {
            exerciseCallback?.let { exerciseClient?.clearUpdateCallback(it) }
            exerciseCallback = null
        }
    }

    private fun startHr(){
        lifecycleScope.launch {
            try {
                isMeasuring.value = true
                startHeartRateExercise(this@MainActivity)
            } catch (t: Throwable) {
                isMeasuring.value = false
                Log.e(TAG, "startHeartRateExercise failed", t)
            }
        }
    }

    private fun stopHr() {
        lifecycleScope.launch {
            try {
                stopHeartRateExercise()
            } finally {
                isMeasuring.value = false
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        lifecycleScope.launch { stopHeartRateExercise() }
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val healthServicesRepository = (application as MainApplication).healthServicesRepository

        setContent {
            // existing sample UI
            MeasureDataApp(
                healthServicesRepository = healthServicesRepository,
                onStartClick = { startHr() },
                onStopClick  = { stopHr() }
            )

            // keep the screen awake only while measuring
            val keepOn by isMeasuring.collectAsState()
            KeepScreenOn(keepOn)

            // your BPM overlay (unchanged)
            val bpm by hrBpm.collectAsState(initial = null)
            androidx.compose.foundation.layout.Box(
                modifier = androidx.compose.ui.Modifier
                    .fillMaxSize()
                    .padding(12.dp)
            ) {
                if (bpm != null) {
                    androidx.wear.compose.material3.Text(
                        text = "${bpm} bpm",
                        fontSize = 24.sp,
                        modifier = androidx.compose.ui.Modifier
                            .align(androidx.compose.ui.Alignment.BottomCenter)
                    )
                }
            }
        }

        if (checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED) {
            requestSensors.launch(Manifest.permission.BODY_SENSORS)
//        } else {
//            startHr()
        }
    }

    private val requestSensors = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
//        if (granted) startHr()
//        else /* show a message */
    }

}

@androidx.compose.runtime.Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(enabled) {
        val previous = view.keepScreenOn
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = previous }
    }
}