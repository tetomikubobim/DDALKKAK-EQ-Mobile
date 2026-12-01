package com.ddalkkak.eq.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
    data object Settings : Route()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.init(this)
        enableEdgeToEdge()
        setContent { DdTheme { App() } }
        autoUpdate()
    }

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
                NavigationBarItem(tab == Route.Settings, { tab(Route.Settings) }, { Icon(Icons.Filled.Settings, null) },
                    label = { Text("설정") }, colors = colors)
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        when (cur) {
            Route.Home -> HomeScreen(m, onOpenProfiles = { tab(Route.Profiles) }, onOpenLink = { go(Route.Link) })
            Route.Profiles -> ProfilesScreen(m, onOpen = { go(Route.Profile(it)) }, onOpenLink = { go(Route.Link) })
            Route.Link -> LinkScreen(m, onBack = ::back)
            Route.Settings -> SettingsScreen(m, onOpenLink = { go(Route.Link) })
            is Route.Profile -> ProfileScreen(m, cur.id, onBack = ::back, onBalance = { go(Route.Balance(cur.id)) })
            is Route.Balance -> BalanceScreen(m, cur.id, onBack = ::back)
        }
    }
}
