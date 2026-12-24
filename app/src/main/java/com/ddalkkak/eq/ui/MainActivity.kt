package com.ddalkkak.eq.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.ddalkkak.eq.engine.AppState

sealed class Route {
    data object Home : Route()
    data object Profiles : Route()
    data object Link : Route()
    data class Profile(val id: String) : Route()
    data class Balance(val id: String) : Route()
    data object Dsp : Route()
    data object Remote : Route()
    data object Settings : Route()
    /** Squiglink 검색. forId 가 있으면 그 프로필의 측정 바꾸기 */
    data class Squig(val forId: String? = null) : Route()
    data object NewProfile : Route()
    data class Tune(val id: String) : Route()
    data class Calib(val id: String) : Route()
    data class Pref(val id: String) : Route()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.init(this)
        enableEdgeToEdge()
        setContent {
            val theme by AppState.theme.collectAsState()
            val dark = when (theme) { "dark" -> true; "light" -> false; else -> androidx.compose.foundation.isSystemInDarkTheme() }
            // 상태바·내비게이션바 아이콘 색을 바탕에 맞춤 (앱에서 고정한 경우도)
            androidx.compose.runtime.LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                )
                window.decorView.setBackgroundColor(if (dark) 0xFF121214.toInt() else android.graphics.Color.WHITE)
            }
            DdTheme(dark) { App() }
        }
        autoUpdate()
    }

    /** 리모컨 화면이 PC 와 이어져 있으면 볼륨 버튼은 PC 볼륨 */
    override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
        val up = e.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
        if (up || e.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (e.action == android.view.KeyEvent.ACTION_DOWN && com.ddalkkak.eq.link.PcRemote.volumeKey(up)) { volumeKeyOurs = true; return true }
            if (e.action == android.view.KeyEvent.ACTION_UP && volumeKeyOurs) { volumeKeyOurs = false; return true }
        }
        return super.dispatchKeyEvent(e)
    }
    private var volumeKeyOurs = false

    override fun onStart() {
        super.onStart()
        com.ddalkkak.eq.engine.DirectStart.shown()
        AppState.ensureService()
    }

    override fun onStop() { com.ddalkkak.eq.engine.DirectStart.hidden(); super.onStop() }

    /** 자동 업데이트: 켜 뒀으면 앱을 열 때 (24시간에 한 번) GitHub 에서 확인 → 받기 → 설치 */
    private fun autoUpdate() {
        if (!AppState.autoUpdate.value) return
        if (System.currentTimeMillis() - AppState.store.updateCheckedAt < 24 * 3600_000L) return
        val app = applicationContext
        Thread({ com.ddalkkak.eq.engine.Updater.run(app, install = true, silent = true) }, "update").start()
    }
}

@Composable
fun App() {
    val stack = remember { mutableStateListOf<Route>(Route.Home) }
    val cur = stack.last()
    val tab = stack.first()
    fun go(r: Route) { stack.add(r) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun tab(r: Route) { stack.clear(); stack.add(r) }
    val pairing by AppState.pairing.collectAsState()
    BackHandler(enabled = stack.size > 1) { back() }

    Scaffold(
        containerColor = C.Bg,
        bottomBar = {
            NavigationBar(containerColor = C.Card) {
                val colors = NavigationBarItemDefaults.colors(selectedIconColor = C.Accent, selectedTextColor = C.Accent,
                    indicatorColor = C.AccentSoft, unselectedIconColor = C.Text2, unselectedTextColor = C.Text2)
                NavigationBarItem(tab == Route.Home, { tab(Route.Home) }, { Icon(Icons.Filled.Home, null) },
                    label = { Text("EQ") }, colors = colors)
                NavigationBarItem(tab == Route.Profiles, { tab(Route.Profiles) }, { Icon(Icons.Filled.List, null) },
                    label = { Text("프로필") }, colors = colors)
                NavigationBarItem(tab == Route.Dsp, { tab(Route.Dsp) },
                    { Icon(androidx.compose.ui.res.painterResource(com.ddalkkak.eq.R.drawable.ic_dsp), null) },
                    label = { Text("DSP") }, colors = colors)
                if (pairing != null || tab == Route.Remote) NavigationBarItem(tab == Route.Remote, { tab(Route.Remote) },
                    { Icon(androidx.compose.ui.res.painterResource(com.ddalkkak.eq.R.drawable.ic_remote), null) },
                    label = { Text("리모컨") }, colors = colors)
                NavigationBarItem(tab == Route.Settings, { tab(Route.Settings) }, { Icon(Icons.Filled.Settings, null) },
                    label = { Text("설정") }, colors = colors)
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        when (cur) {
            Route.Home -> HomeScreen(m, onOpenProfile = { go(Route.Profile(it)) }, onOpenProfiles = { tab(Route.Profiles) },
                onOpenLink = { go(Route.Link) }, onSquig = { go(Route.Squig()) }, onOpenDsp = { tab(Route.Dsp) })
            Route.Profiles -> ProfilesScreen(m, onOpen = { go(Route.Profile(it)) }, onOpenLink = { go(Route.Link) },
                onSquig = { go(Route.Squig()) })
            Route.Link -> LinkScreen(m, onBack = ::back)
            Route.Dsp -> DspScreen(m)
            Route.Remote -> RemoteScreen(m)
            Route.Settings -> SettingsScreen(m, onOpenLink = { go(Route.Link) })
            is Route.Profile -> ProfileScreen(m, cur.id, onBack = ::back, onBalance = { go(Route.Balance(cur.id)) },
                onTune = { go(Route.Tune(cur.id)) }, onCalib = { go(Route.Calib(cur.id)) }, onPref = { go(Route.Pref(cur.id)) })
            is Route.Squig -> SquigScreen(m, onBack = ::back, useLabel = if (cur.forId != null) "이 측정으로 바꾸기" else "이 측정으로 새 프로필",
                onUse = { meas ->
                    val id = cur.forId
                    if (id == null) { com.ddalkkak.eq.tune.TuneHub.pending = meas; back(); go(Route.NewProfile) }
                    else { replaceMeasurement(id, meas); back() }
                })
            Route.NewProfile -> NewProfileScreen(m, onBack = ::back, onCreated = { id -> back(); go(Route.Profile(id)) })
            is Route.Tune -> TuneScreen(m, cur.id, onBack = ::back, onChangeMeasurement = { go(Route.Squig(cur.id)) })
            is Route.Calib -> CalibScreen(m, cur.id, onBack = ::back)
            is Route.Pref -> PrefScreen(m, cur.id, onBack = ::back)
            is Route.Balance -> BalanceScreen(m, cur.id, onBack = ::back)
        }
    }
}

/** 측정만 바꾸고 AutoEQ 다시 (취향·개인화는 그대로) */
private fun replaceMeasurement(id: String, m: com.ddalkkak.eq.tune.TuneHub.Measured) =
    com.ddalkkak.eq.engine.Refit.request(id) { it.copy(channels = m.channels, measPick = m.pick, measSource = m.source) }
