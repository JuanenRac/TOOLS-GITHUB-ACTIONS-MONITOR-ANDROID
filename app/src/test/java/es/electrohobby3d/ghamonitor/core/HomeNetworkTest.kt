package es.electrohobby3d.ghamonitor.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNetworkTest {
    private val config = Assets.config()
    private val home = "http://192.168.1.50:8765"

    @Test fun onlyPlainHttpToAnotherMachineIsBoundToTheHomeWifi() {
        assertTrue(HomeNetwork.maySend(home, true, listOf("casa"), "casa"))
        assertFalse(HomeNetwork.maySend(home, true, listOf("casa"), "hotel"))
        assertFalse(HomeNetwork.maySend(home, true, listOf("casa"), null))
        assertFalse(HomeNetwork.maySend(home, true, emptyList(), "casa"))
        assertTrue(HomeNetwork.maySend(home, false, emptyList(), "hotel"))
        assertTrue(HomeNetwork.maySend("https://192.168.1.50", true, emptyList(), null))
        assertTrue(HomeNetwork.maySend("http://127.0.0.1:8765", true, emptyList(), null))
        assertNull(HomeNetwork.wifiName("<unknown ssid>"))
        assertEquals("casa", HomeNetwork.wifiName("\"casa\""))
    }

    @Test fun onAnotherWifiNothingIsSentAndTheRemoteServerAnswers() {
        val atHomeAddress = FakeTransport.ok("{}")
        var wifi = "hotel"
        val guarded = HomeNetworkTransport(atHomeAddress) { HomeNetwork.maySend(home, true, listOf("casa"), wifi) }
        val routes = listOf(
            Route("home", "home", MonitorApi(home, "the-token", "", guarded, config), unproven = true),
            Route("vpn", "vpn", MonitorApi("https://vpn.example", "other-token", "", FakeTransport.ok("{}"), config)),
        )
        val monitor = RoutedMonitor(routes, skipMs = 60_000, clock = { 0L })
        monitor.ask { it.logout() }
        assertEquals("vpn", monitor.activeId)
        assertTrue(atHomeAddress.requests.isEmpty())
        wifi = "casa"
        monitor.ask { it.logout() }
        assertEquals("home", monitor.activeId)            // back home it is asked at once
        assertEquals("the-token", atHomeAddress.requests.single().headers["X-Monitor-Access"])
    }

    @Test fun theWifiNamesBelongToTheSavedAddress() {
        val settings = SettingsRepository(MemoryStore(), ReverseBox())
        assertTrue(settings.load().homeWifiOnly)
        settings.save(home, "token")
        settings.addHomeNetwork("casa")
        settings.save(home, "")
        assertEquals(listOf("casa"), settings.load().homeNetworks)
        settings.save("http://192.168.1.60:8765", "token")
        assertTrue(settings.load().homeNetworks.isEmpty())
        settings.addHomeNetwork("casa")
        settings.savePaired(home, "device-token")
        assertTrue(settings.load().homeNetworks.isEmpty())
        settings.setHomeWifiOnly(false)
        assertFalse(settings.load().homeWifiOnly)
    }

    @Test fun aRefusedRequestIsToldAsNotTheHomeWifi() {
        val guarded = HomeNetworkTransport(FakeTransport.ok("{}")) { false }
        val api = MonitorApi(home, "t", "", guarded, config)
        val failure = runCatching { api.health() }.exceptionOrNull() as ApiException
        assertEquals(ErrorKey.NOT_HOME_WIFI, failure.key)
    }
}
