package cn.edu.haust.lite

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import cn.edu.haust.lite.data.DemoRepository
import cn.edu.haust.lite.data.HaustApi
import cn.edu.haust.lite.data.SessionStore
import cn.edu.haust.lite.model.CampusCardSummary
import cn.edu.haust.lite.model.MessageItem
import cn.edu.haust.lite.model.NewsItem
import cn.edu.haust.lite.model.ScheduleEvent
import cn.edu.haust.lite.model.ServiceItem
import cn.edu.haust.lite.model.TaskItem
import cn.edu.haust.lite.model.UserProfile
import cn.edu.haust.lite.ui.HomeScreen
import cn.edu.haust.lite.ui.InboxScreen
import cn.edu.haust.lite.ui.LoginScreen
import cn.edu.haust.lite.ui.ProfileScreen
import cn.edu.haust.lite.ui.ScheduleScreen
import cn.edu.haust.lite.ui.ServiceScreen
import cn.edu.haust.lite.ui.WebViewActivity
import cn.edu.haust.lite.ui.theme.HaustLiteTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

private enum class MainTab(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Default.Home),
    SERVICE("服务", Icons.Default.Apps),
    SCHEDULE("课表", Icons.Default.CalendarMonth),
    INBOX("消息", Icons.Default.Notifications),
    PROFILE("我的", Icons.Default.Person)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = SessionStore(this)
        setContent {
            HaustLiteRoot(session = session)
        }
    }
}

@Composable
private fun HaustLiteRoot(session: SessionStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var darkTheme by remember { mutableStateOf(session.darkTheme) }
    var isLoggedIn by remember { mutableStateOf(session.isLoggedIn) }
    var isDemo by remember { mutableStateOf(session.isDemoMode) }
    var currentTab by remember { mutableStateOf(MainTab.HOME) }

    var profile by remember { mutableStateOf(session.decodeJwtProfile()) }
    var summary by remember { mutableStateOf(CampusCardSummary()) }
    var services by remember { mutableStateOf<List<ServiceItem>>(emptyList()) }
    var news by remember { mutableStateOf<List<NewsItem>>(emptyList()) }
    var baseCurrentWeek by remember { mutableIntStateOf(1) }
    var currentWeek by remember { mutableIntStateOf(1) }
    var scheduleEvents by remember { mutableStateOf<List<ScheduleEvent>>(emptyList()) }
    var messages by remember { mutableStateOf<List<MessageItem>>(emptyList()) }
    var tasks by remember { mutableStateOf<List<TaskItem>>(emptyList()) }

    fun loadAllData() {
        if (session.isDemoMode) {
            profile = session.decodeJwtProfile()
            summary = DemoRepository.summary
            services = DemoRepository.services
            news = DemoRepository.news
            currentWeek = 12
            scheduleEvents = DemoRepository.schedule
            messages = DemoRepository.messages
            tasks = DemoRepository.tasks
            return
        }
        val token = session.idToken
        if (token.isBlank()) return
        scope.launch {
            profile = session.decodeJwtProfile()
            val profJob = async { HaustApi.fetchUserProfile(token) }
            val sumJob = async { HaustApi.fetchCampusSummary(token) }
            val svcJob = async { HaustApi.fetchAllServices(token) }
            val newsJob = async { HaustApi.fetchNews(token) }
            val weekJob = async { HaustApi.fetchCurrentWeek(token) }
            val msgJob = async { HaustApi.fetchMessages(token) }
            val todoJob = async { HaustApi.fetchTasks(token, "todo") }
            val doneJob = async { HaustApi.fetchTasks(token, "done") }
            val applyJob = async { HaustApi.fetchTasks(token, "apply") }

            profJob.await()?.let { if (it.userName.isNotBlank()) profile = it }
            summary = sumJob.await()
            services = svcJob.await()
            news = newsJob.await()
            val wk = weekJob.await()
            baseCurrentWeek = wk
            currentWeek = wk
            scheduleEvents = HaustApi.fetchScheduleEvents(token, 0)
            messages = msgJob.await()
            tasks = todoJob.await() + doneJob.await() + applyJob.await()
        }
    }

    val casLoginLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            isDemo = false
            isLoggedIn = true
            loadAllData()
        }
    }

    LaunchedEffect(isLoggedIn, isDemo) {
        if (isLoggedIn) loadAllData()
    }

    HaustLiteTheme(darkTheme = darkTheme) {
        if (!isLoggedIn) {
            LoginScreen(
                initialAccount = session.cachedAccount,
                onLoginSuccess = { acc, token ->
                    session.cachedAccount = acc
                    session.idToken = token
                    session.isDemoMode = false
                    isDemo = false
                    isLoggedIn = true
                },
                onOpenCasWebLogin = {
                    casLoginLauncher.launch(WebViewActivity.createCasLoginIntent(context))
                },
                onEnterDemoMode = {
                    session.isDemoMode = true
                    isDemo = true
                    isLoggedIn = true
                }
            )
        } else {
            Scaffold(
                bottomBar = {
                    NavigationBar {
                        MainTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(modifier = Modifier.padding(innerPadding)) {
                    when (currentTab) {
                        MainTab.HOME -> HomeScreen(
                            profile = profile,
                            summary = summary,
                            quickServices = services.filter { it.isCollected }.ifEmpty { services },
                            news = news,
                            isDemo = isDemo,
                            onRefresh = { loadAllData() },
                            onOpenService = { svc ->
                                WebViewActivity.openService(context, svc.name, svc.url, tokenAccept = svc.tokenAccept)
                            },
                            onOpenNewsUrl = { title, url ->
                                WebViewActivity.openService(context, title, url)
                            }
                        )

                        MainTab.SERVICE -> ServiceScreen(
                            services = services,
                            onOpenService = { svc ->
                                WebViewActivity.openService(context, svc.name, svc.url, tokenAccept = svc.tokenAccept)
                            },
                            onToggleCollect = { svc ->
                                val target = !svc.isCollected
                                services = services.map {
                                    if (it.id == svc.id) it.copy(isCollected = target) else it
                                }
                                if (!isDemo) {
                                    scope.launch {
                                        HaustApi.toggleCollectService(session.idToken, svc.id, target)
                                    }
                                }
                            }
                        )

                        MainTab.SCHEDULE -> {
                            val courseSvc = services.firstOrNull { it.name.contains("课表") }
                            ScheduleScreen(
                                currentWeek = currentWeek,
                                events = scheduleEvents,
                                onChangeWeek = { wk ->
                                    currentWeek = wk
                                    if (!isDemo) {
                                        scope.launch {
                                            scheduleEvents = HaustApi.fetchScheduleEvents(
                                                session.idToken,
                                                wk - baseCurrentWeek
                                            )
                                        }
                                    }
                                },
                                onAddPersonalEvent = { title, location, day, section ->
                                    val newEv = ScheduleEvent(
                                        id = "local_${System.currentTimeMillis()}",
                                        title = title,
                                        location = location,
                                        dayOfWeek = day,
                                        startSection = section,
                                        endSection = (section + 1).coerceAtMost(12),
                                        isPersonal = true
                                    )
                                    scheduleEvents = scheduleEvents + newEv
                                    if (!isDemo) {
                                        scope.launch {
                                            HaustApi.savePersonalSchedule(
                                                session.idToken, title, location, day, section
                                            )
                                        }
                                    }
                                },
                                onOpenCourseTableService = courseSvc?.let { svc ->
                                    {
                                        WebViewActivity.openService(
                                            context,
                                            svc.name,
                                            svc.url,
                                            tokenAccept = svc.tokenAccept
                                        )
                                    }
                                },
                                onOpenWebVpn = {
                                    WebViewActivity.openService(
                                        context,
                                        "河科大 WebVPN",
                                        "https://vpn.haust.edu.cn/",
                                        useCasSso = false
                                    )
                                }
                            )
                        }

                        MainTab.INBOX -> InboxScreen(
                            messages = messages,
                            tasks = tasks,
                            onMarkAllRead = {
                                messages = messages.map { it.copy(isRead = true) }
                                if (!isDemo) {
                                    scope.launch { HaustApi.markAllMessagesRead(session.idToken) }
                                }
                            },
                            onOpenUrl = { title, url ->
                                WebViewActivity.openService(context, title, url)
                            }
                        )

                        MainTab.PROFILE -> ProfileScreen(
                            profile = profile,
                            isDemo = isDemo,
                            darkTheme = darkTheme,
                            onToggleDarkTheme = { enabled ->
                                darkTheme = enabled
                                session.darkTheme = enabled
                            },
                            onOpenWebPortal = { title, url ->
                                WebViewActivity.openService(context, title, url)
                            },
                            onLogout = {
                                session.logout()
                                isDemo = false
                                isLoggedIn = false
                                currentTab = MainTab.HOME
                            }
                        )
                    }
                }
            }
        }
    }
}
