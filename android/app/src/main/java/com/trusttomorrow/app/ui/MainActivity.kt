package com.trusttomorrow.app.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.trusttomorrow.app.data.Store
import com.trusttomorrow.app.guard.GuardService
import kotlinx.coroutines.delay

enum class Screen { SETUP, HOME, EDITOR, SENTENCES, ESCAPE, PROTECTION, PASSWORD, RESET }

val Navy = Color(0xFF1F2A44)
val Amber = Color(0xFFE8A33D)
val Paper = Color(0xFFF7F4EE)
val LockRed = Color(0xFFB3412F)
val LimitBlue = Color(0xFF2F6DB3)
val FreeGreen = Color(0xFF3C8D5A)

class MainActivity : ComponentActivity() {
    private val notiPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) notiPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Navy, onPrimary = Color.White,
                    secondary = Amber, onSecondary = Navy,
                    background = Paper, surface = Paper,
                    error = LockRed,
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding()) { AppRoot() }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        GuardService.start(this)
        GuardService.requestSync(this)
    }
}

@Composable
fun AppRoot() {
    val ctx = LocalContext.current
    fun loggedIn() = Store(ctx).let { it.config != null && !it.needsLogin }
    var screen by remember { mutableStateOf(if (loggedIn()) Screen.HOME else Screen.SETUP) }
    var resetEmail by remember { mutableStateOf("") }
    // 1초마다 화면 갱신 (남은 시간, 동기화 결과 반영)
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }
    // 로그인하지 않은 채로 재설정 화면에서 돌아가면 로그인 화면이다
    val back = { screen = if (screen == Screen.RESET && !loggedIn()) Screen.SETUP else Screen.HOME }
    BackHandler(enabled = screen != Screen.HOME && screen != Screen.SETUP) { back() }
    val go: (Screen) -> Unit = { screen = it }
    when (screen) {
        Screen.SETUP -> SetupScreen(onForgot = { resetEmail = it; screen = Screen.RESET }, onDone = { screen = Screen.HOME })
        Screen.RESET -> {
            val fixed = remember { loggedIn() }
            ResetScreen(if (fixed) Store(ctx).config!!.email else resetEmail, fixed, onBack = back, onDone = { screen = Screen.HOME })
        }
        Screen.HOME -> HomeScreen(tick, go)
        Screen.EDITOR -> EditorScreen(go)
        Screen.SENTENCES -> SentencesScreen(go)
        Screen.ESCAPE -> EscapeScreen(tick, go)
        Screen.PROTECTION -> ProtectionScreen(tick, go)
        Screen.PASSWORD -> PasswordScreen(go)
    }
}
