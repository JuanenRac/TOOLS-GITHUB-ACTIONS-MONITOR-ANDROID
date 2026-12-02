// TOOLS-GITHUB-ACTIONS-MONITOR-ANDROID - the state of every screen and the calls to the monitor, off the main thread.
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D). GPL-3.0-or-later.
package es.electrohobby3d.ghamonitor

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import es.electrohobby3d.ghamonitor.core.AlertList
import es.electrohobby3d.ghamonitor.core.ApiConfig
import es.electrohobby3d.ghamonitor.core.ApiException
import es.electrohobby3d.ghamonitor.core.AppConfig
import es.electrohobby3d.ghamonitor.core.AuthState
import es.electrohobby3d.ghamonitor.core.ChannelLink
import es.electrohobby3d.ghamonitor.core.ConfigException
import es.electrohobby3d.ghamonitor.core.ConnectionPlan
import es.electrohobby3d.ghamonitor.core.DeepLink
import es.electrohobby3d.ghamonitor.core.Endpoint
import es.electrohobby3d.ghamonitor.core.ErrorKey
import es.electrohobby3d.ghamonitor.core.HttpUrlTransport
import es.electrohobby3d.ghamonitor.core.LessonList
import es.electrohobby3d.ghamonitor.core.LinkCheck
import es.electrohobby3d.ghamonitor.core.NotifyChannel
import es.electrohobby3d.ghamonitor.core.MonitorApi
import es.electrohobby3d.ghamonitor.core.MonitorSettings
import es.electrohobby3d.ghamonitor.core.MonitorUrl
import es.electrohobby3d.ghamonitor.core.Proposal
import es.electrohobby3d.ghamonitor.core.ProposalLink
import es.electrohobby3d.ghamonitor.core.ProfileKind
import es.electrohobby3d.ghamonitor.core.ProfileProblem
import es.electrohobby3d.ghamonitor.core.ProfileRepository
import es.electrohobby3d.ghamonitor.core.ProposalList
import es.electrohobby3d.ghamonitor.core.RemoteProfile
import es.electrohobby3d.ghamonitor.core.RetryingTransport
import es.electrohobby3d.ghamonitor.core.RoutedMonitor
import es.electrohobby3d.ghamonitor.core.Route
import es.electrohobby3d.ghamonitor.core.SettingsRepository
import es.electrohobby3d.ghamonitor.core.Summary
import es.electrohobby3d.ghamonitor.core.TeamHealth
import es.electrohobby3d.ghamonitor.core.Transport
import es.electrohobby3d.ghamonitor.core.UrlCheck
import es.electrohobby3d.ghamonitor.core.UrlProblem
import es.electrohobby3d.ghamonitor.core.loadSummary
import es.electrohobby3d.ghamonitor.core.sessionIsOver
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Notice { SETTINGS_SAVED, TOKEN_FORGOTTEN, CONNECTED, SIGNED_OUT, PROFILE_SAVED, PROFILE_DELETED, CHANNEL_SAVED }

/** The proposal open on the screen: [linkMismatch] is true when it was opened by a link whose hash is not the content the monitor holds now. */
data class ProposalDetail(val proposal: Proposal, val linkMismatch: Boolean)

data class UiState(
    val configProblem: Boolean = false,
    val settings: MonitorSettings = MonitorSettings("", ""),
    val tab: Int = 0,
    val loading: Boolean = false,
    val error: ErrorKey? = null,
    val notice: Notice? = null,
    val urlProblem: UrlProblem? = null,
    val profiles: List<RemoteProfile> = emptyList(),
    val profilesWithToken: Set<String> = emptySet(),
    val profileUrlProblem: UrlProblem? = null,
    val profileProblem: ProfileProblem? = null,
    val channelLinkBad: Boolean = false,
    val activeRoute: String = "",
    val auth: AuthState? = null,
    val summary: Summary? = null,
    val alerts: AlertList? = null,
    val alertLevel: String? = null,
    val repos: TeamHealth? = null,
    val repoFilter: String = "",
    val proposals: ProposalList? = null,
    val lessons: LessonList? = null,
    val proposalFilter: String? = null,
    val detail: ProposalDetail? = null,
)

class MonitorViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        const val PREFS = "ghamonitor_settings"
    }

    private val config: AppConfig? = try {
        AppConfig.parse(app.assets.open("app_config.json").bufferedReader().use { it.readText() })
    } catch (e: ConfigException) {
        null
    } catch (e: IOException) {
        null
    }
    private val settingsRepo = SettingsRepository(
        PreferencesStore(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)), KeystoreBox(), showLessonsByDefault = config?.lessons?.enabledByDefault ?: false,
        remoteByDefault = config?.remote?.enabledByDefault ?: false, relayByDefault = config?.remote?.relayEnabledByDefault ?: false,
    )
    private val profileRepo = ProfileRepository(PreferencesStore(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)), KeystoreBox(), maxProfiles = config?.remote?.maxProfiles ?: 8)

    private val _ui = MutableStateFlow(UiState(configProblem = config == null))
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var api: RoutedMonitor? = null

    init {
        reloadSettings()
    }

    // ---- settings and signing in ----------------------------------------------------------------------------------------------------------------------

    /** Reads what is kept and makes a client for it; what was shown belonged to the settings before, so it goes. */
    private fun reloadSettings() {
        val cfg = config ?: return
        val settings = settingsRepo.load()
        val profiles = profileRepo.list()
        val home = if (settings.configured) Endpoint(ConnectionPlan.HOME, "", settings.baseUrl, settings.token) else null
        val remotes = if (settings.remoteEnabled) profiles.mapNotNull { profileRepo.endpoint(it) } else emptyList()
        val plan = ConnectionPlan.build(home, settings.remoteEnabled, remotes, settings.route)
        api = if (plan.isEmpty()) null else RoutedMonitor(plan.map { routeFor(cfg, it, settings.session, plan.size > 1) }, cfg.remote.skipAfterFailureMs.toLong())
        _ui.update { it.copy(settings = settings, profiles = profiles, profilesWithToken = profiles.filter { p -> profileRepo.hasToken(p.id) }.map { p -> p.id }.toSet(), activeRoute = "", loading = false, auth = null, summary = null, alerts = null, repos = null, proposals = null, lessons = null, detail = null) }
    }

    /** One route: a remote one gets its own timeouts, its pin and a bounded retry of the reads; the home one is only probed briefly when there is another way to try. */
    private fun routeFor(cfg: AppConfig, endpoint: Endpoint, session: String, hasAlternative: Boolean): Route {
        val timeouts = when {
            endpoint.remote -> ApiConfig(cfg.remote.connectTimeoutMs, cfg.remote.readTimeoutMs, cfg.api.maxResponseBytes)
            hasAlternative -> cfg.api.copy(connectTimeoutMs = cfg.remote.homeProbeConnectMs)
            else -> cfg.api
        }
        val base: Transport = HttpUrlTransport(timeouts, endpoint.pins)
        val transport: Transport = if (endpoint.remote) RetryingTransport(base, cfg.remote.attempts, cfg.remote.backoffMs.toLong()) else base
        return Route(endpoint.id, endpoint.name, MonitorApi(endpoint.baseUrl, endpoint.token, session, transport, cfg, endpoint.extraHeaders))
    }

    /** Keeps the address and the token, then asks the monitor who we are: that says whether the token is right and whether it also asks a person to sign in. */
    fun saveSettings(url: String, token: String) {
        when (val checked = MonitorUrl.check(url)) {
            is UrlCheck.Bad -> _ui.update { it.copy(urlProblem = checked.reason, notice = null) }
            is UrlCheck.Good -> {
                settingsRepo.save(checked.base, token)
                reloadSettings()
                _ui.update { it.copy(urlProblem = null, notice = Notice.SETTINGS_SAVED, error = null) }
                if (api != null) checkConnection()
            }
        }
    }

    fun checkConnection() {
        call({ it.me() }) { auth ->
            // /api/auth/me answers 200 for a session that ran out: forget it, or the settings would keep saying "signed in" and offer no way to sign in again
            val over = sessionIsOver(auth, _ui.value.settings.session)
            if (over) {
                settingsRepo.forgetSession()
                reloadSettings()
            }
            val problem = if (auth.bootstrap) ErrorKey.BOOTSTRAP else if (over) ErrorKey.SIGN_IN else null
            _ui.update { it.copy(auth = auth, notice = if (auth.needsSignIn) null else Notice.CONNECTED, error = problem) }
        }
    }

    /** The password goes to the monitor and nowhere else; what is kept is the session it gives back, sealed. */
    fun signIn(user: String, password: String) {
        if (user.isBlank() || password.isEmpty()) {
            _ui.update { it.copy(error = ErrorKey.INVALID_CREDENTIALS, notice = null) }
            return
        }
        call({ it.login(user.trim(), password) }) { session ->
            settingsRepo.saveSession(session.user, session.token)
            reloadSettings()
            checkConnection()
        }
    }

    fun signOut() {
        val client = api
        settingsRepo.forgetSession()
        reloadSettings()
        _ui.update { it.copy(notice = Notice.SIGNED_OUT, error = null) }
        if (client != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    client.ask { it.logout() }
                } catch (e: ApiException) {
                    // the session is gone from this phone either way; the monitor ends it by itself when it runs out
                }
            }
        }
    }

    // ---- remote access: the master switch, the choice of route and the remote servers -------------------------------------------------------------------

    fun setRemoteEnabled(on: Boolean) {
        settingsRepo.setRemoteEnabled(on)
        reloadSettings()
    }

    /** "auto", "home" or the id of a remote server. */
    fun setRoute(choice: String) {
        settingsRepo.setRoute(choice)
        reloadSettings()
    }

    /** Remembers the chat the monitor sends its alerts to and the link that opens it; a link that cannot be opened safely is refused. */
    fun saveChannel(channel: NotifyChannel, link: String) {
        when (val checked = ChannelLink.check(link)) {
            is LinkCheck.Bad -> _ui.update { it.copy(channelLinkBad = true, notice = null) }
            is LinkCheck.Good -> {
                settingsRepo.setChannel(channel, checked.link)
                reloadSettings()
                _ui.update { it.copy(channelLinkBad = false, notice = Notice.CHANNEL_SAVED, error = null) }
            }
        }
    }

    /** Only records the choice: the monitor has no push service yet, so nothing is sent or received. */
    fun setRelay(on: Boolean) {
        settingsRepo.setRelay(on)
        reloadSettings()
    }

    /** Checks the address for its kind, then keeps the server. [id] blank makes a new one. */
    fun saveProfile(
        id: String, name: String, kind: ProfileKind, url: String, token: String, pin: String, headerName: String, headerValue: String, headerName2: String = "", headerValue2: String = "",
    ) {
        when (val checked = MonitorUrl.checkRemote(kind, url)) {
            is UrlCheck.Bad -> _ui.update { it.copy(profileUrlProblem = checked.reason, profileProblem = null, notice = null) }
            is UrlCheck.Good -> {
                val problem = profileRepo.save(id, name, kind, checked.base, token, pin, headerName, headerValue, headerName2, headerValue2)
                reloadSettings()
                _ui.update { it.copy(profileUrlProblem = null, profileProblem = problem, notice = if (problem == null) Notice.PROFILE_SAVED else null, error = null) }
            }
        }
    }

    fun deleteProfile(id: String) {
        profileRepo.delete(id)
        if (_ui.value.settings.route == id) settingsRepo.setRoute(ConnectionPlan.AUTO)
        reloadSettings()
        _ui.update { it.copy(notice = Notice.PROFILE_DELETED, error = null) }
    }

    fun forgetToken() {
        settingsRepo.forgetToken()
        reloadSettings()
        _ui.update { it.copy(notice = Notice.TOKEN_FORGOTTEN, error = null) }
    }

    // ---- calls ----------------------------------------------------------------------------------------------------------------------------------------

    /** Runs [block] with the client off the main thread; [done] runs on the main one. Any failure ends in [UiState.error]. */
    private fun <T> call(block: (MonitorApi) -> T, done: (T) -> Unit) {
        val client = api
        if (client == null) {
            _ui.update { it.copy(error = ErrorKey.NOT_CONFIGURED) }
            return
        }
        _ui.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val result: Result<T> = withContext(Dispatchers.IO) {
                try {
                    Result.success(client.ask(block))
                } catch (e: ApiException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Result.failure(ApiException(ErrorKey.UNKNOWN))
                }
            }
            if (client !== api) return@launch      // the settings changed while the monitor was being asked
            val value = result.getOrNull()
            if (result.isSuccess && value != null) {
                _ui.update { it.copy(loading = false, activeRoute = client.activeId) }
                done(value)
            } else {
                failed((result.exceptionOrNull() as? ApiException)?.key ?: ErrorKey.UNKNOWN)
            }
        }
    }

    /** A session that ran out is forgotten, and the settings show the sign-in again. */
    private fun failed(key: ErrorKey) {
        if (key == ErrorKey.SIGN_IN) {
            settingsRepo.forgetSession()
            reloadSettings()
            _ui.update { it.copy(auth = AuthState(teamMode = true, authenticated = false, bootstrap = false, user = "", role = "")) }
        }
        _ui.update { it.copy(loading = false, error = key, notice = null) }
    }

    /** With no answer at all from a route the summary is thrown as a failure, so the next route is tried; a summary that has some parts is shown as it is. */
    fun refreshSummary() = call({ api -> loadSummary(api).also { if (it.health == null && it.error in RoutedMonitor.FALLBACK) throw ApiException(it.error!!) } }) { data ->
        if (data.error == ErrorKey.SIGN_IN) failed(ErrorKey.SIGN_IN) else _ui.update { it.copy(summary = data) }
    }

    fun loadAlerts() {
        val level = _ui.value.alertLevel
        // an answer for a filter that is no longer chosen is dropped: it can arrive after the newer one
        call({ it.alerts(level) }) { list -> _ui.update { if (it.alertLevel == level) it.copy(alerts = list) else it } }
    }

    fun setAlertLevel(level: String?) {
        _ui.update { it.copy(alertLevel = level, alerts = null) }
        loadAlerts()
    }

    fun loadRepos(filter: String = _ui.value.repoFilter) {
        val text = filter.trim().take(80)
        _ui.update { it.copy(repoFilter = text) }
        call({ it.teamHealth(text) }) { team -> _ui.update { if (it.repoFilter == text) it.copy(repos = team) else it } }
    }

    fun loadProposals() = call({ it.proposals() }) { list -> _ui.update { it.copy(proposals = list) } }

    fun loadLessons() = call({ it.lessons() }) { list -> _ui.update { it.copy(lessons = list) } }

    /** The lessons tab is only there when this is on; turning it off forgets what was read. */
    fun setShowLessons(on: Boolean) {
        settingsRepo.setShowLessons(on)
        _ui.update { it.copy(settings = it.settings.copy(showLessons = on), lessons = null) }
    }

    fun setProposalFilter(status: String?) { _ui.update { it.copy(proposalFilter = status) } }

    fun openProposal(proposal: Proposal) { _ui.update { it.copy(detail = ProposalDetail(proposal, false)) } }

    private fun openLinked(link: ProposalLink) = call({ it.proposals() }) { list ->
        val found = list.items.firstOrNull { it.id == link.proposalId }
        _ui.update { s ->
            if (found == null) s.copy(proposals = list, error = ErrorKey.NOT_FOUND) else s.copy(proposals = list, detail = ProposalDetail(found, !DeepLink.matches(link, found)))
        }
    }

    fun closeProposal() { _ui.update { it.copy(detail = null) } }

    // ---- navigation -----------------------------------------------------------------------------------------------------------------------------------

    fun selectTab(tab: Int) { _ui.update { it.copy(tab = tab, error = null, notice = null, detail = null) } }

    /** A link (ghamon://proposal/...): open what it names. A link never decides anything. */
    fun handleIntent(intent: Intent?) {
        val link = DeepLink.parse(intent?.dataString) ?: return
        selectTab(MainActivity.TAB_PROPOSALS)
        openLinked(link)
    }
}
