package es.electrohobby3d.ghamonitor.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {
    @Test fun privateAndLocalNamesAreOnTheLocalNetwork() {
        for (url in listOf("http://192.168.1.50:8765", "https://10.0.0.2", "http://172.16.4.4", "http://169.254.1.1", "https://monitor.local:8765")) assertTrue(url, LocalNetwork.isLocal(url))
        for (url in listOf("http://127.0.0.1:8765", "http://localhost", "https://monitor.example.com", "https://8.8.8.8", "http://172.32.0.1", "", "not an address")) assertFalse(url, LocalNetwork.isLocal(url))
    }

    @Test fun onlyANewPhoneWithoutThePermissionIsBlocked() {
        val home = "http://192.168.1.50:8765"
        assertTrue(LocalNetwork.blocks(home, 37, granted = false))
        assertFalse(LocalNetwork.blocks(home, 36, granted = false))
        assertFalse(LocalNetwork.blocks(home, 37, granted = true))
        assertFalse(LocalNetwork.blocks("https://monitor.example.com", 37, granted = false))
    }
}
