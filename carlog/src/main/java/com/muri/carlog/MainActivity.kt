package com.muri.carlog

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import com.muri.carlog.notify.ReminderWorker
import com.muri.carlog.ui.AppTheme
import com.muri.carlog.ui.AppViewModel
import com.muri.carlog.ui.IntervalsScreen
import com.muri.carlog.ui.RecordDetailScreen
import com.muri.carlog.ui.RecordEditScreen
import com.muri.carlog.ui.ScanScreen
import com.muri.carlog.ui.Screen
import com.muri.carlog.ui.SettingsScreen
import com.muri.carlog.ui.VehicleDetailScreen
import com.muri.carlog.ui.VehicleEditScreen
import com.muri.carlog.ui.VehicleListScreen

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ReminderWorker.createChannel(this)
        ReminderWorker.schedule(this)
        if (savedInstanceState == null) openFromNotification(intent)
        setContent {
            AppTheme {
                val vm = viewModel
                BackHandler(enabled = vm.screen != Screen.Vehicles) { vm.back() }
                when (val screen = vm.screen) {
                    Screen.Vehicles -> VehicleListScreen(vm)
                    is Screen.VehicleEdit -> {
                        val draft = vm.vehicleDraft
                        if (draft != null) VehicleEditScreen(vm, draft) else LaunchedEffect(Unit) { vm.back() }
                    }
                    is Screen.VehicleDetail -> {
                        val vehicle = vm.vehicle(screen.vehicleId)
                        if (vehicle != null) VehicleDetailScreen(vm, vehicle) else LaunchedEffect(Unit) { vm.back() }
                    }
                    is Screen.Scan -> {
                        val vehicle = vm.vehicle(screen.vehicleId)
                        if (vehicle != null) ScanScreen(vm, vehicle) else LaunchedEffect(Unit) { vm.back() }
                    }
                    is Screen.RecordEdit -> {
                        val draft = vm.recordDraft
                        if (draft != null) RecordEditScreen(vm, draft) else LaunchedEffect(Unit) { vm.back() }
                    }
                    is Screen.RecordDetail -> {
                        val record = vm.record(screen.recordId)
                        if (record != null) RecordDetailScreen(vm, record) else LaunchedEffect(Unit) { vm.back() }
                    }
                    is Screen.Intervals -> {
                        val vehicle = vm.vehicle(screen.vehicleId)
                        if (vehicle != null) IntervalsScreen(vm, vehicle) else LaunchedEffect(Unit) { vm.back() }
                    }
                    Screen.Settings -> SettingsScreen(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromNotification(intent)
    }

    /** A tap on a reminder notification opens that vehicle. */
    private fun openFromNotification(intent: Intent?) {
        val id = intent?.getStringExtra(ReminderWorker.EXTRA_VEHICLE) ?: return
        if (viewModel.vehicle(id) != null) viewModel.open(Screen.VehicleDetail(id))
    }
}
