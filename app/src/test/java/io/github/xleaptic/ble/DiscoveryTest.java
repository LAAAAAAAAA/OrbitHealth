package io.github.xleaptic.ble;

import org.junit.Test;

import io.github.xleaptic.ble.RingClient.Discovery;
import io.github.xleaptic.ble.RingClient.Match;
import io.github.xleaptic.ble.RingClient.Source;

import static org.junit.Assert.*;

public class DiscoveryTest {
    private static final String ADDRESS = "AA:BB:CC:DD:EE:FF";

    @Test public void identifiesUnnamedRingsAndDistinguishesNameHints() {
        assertEquals(Match.LAST_USED, Discovery.identify(ADDRESS, "aa:bb:cc:dd:ee:ff", null, false));
        assertEquals(Match.COMMAND_SERVICE, Discovery.identify(ADDRESS, "", null, true));
        assertEquals(Match.NAME, Discovery.identify(ADDRESS, "", "SmartRing-27", false));
        assertEquals(Match.UNKNOWN, Discovery.identify(ADDRESS, "", "Hearing Aid", false));
        assertEquals(Match.UNKNOWN, Discovery.identify(ADDRESS, "", null, false));
    }

    @Test public void keepsNameAndServiceEvidenceAcrossAdvertisements() {
        Discovery bonded = new Discovery(ADDRESS, "Leaptic", Source.BONDED, Match.NAME, true, null);
        Discovery broadcast = new Discovery(ADDRESS, null, Source.ADVERTISEMENT, Match.COMMAND_SERVICE, false, -60);
        assertTrue(bonded.connectable);
        assertFalse(broadcast.merge(bonded).connectable);
        Discovery seen = bonded.merge(broadcast);
        assertEquals(Source.BONDED, seen.source);
        assertEquals(Match.COMMAND_SERVICE, seen.match);
        assertEquals("Leaptic", seen.name);
        assertFalse(seen.connectable);

        Discovery connectable = new Discovery(ADDRESS, null, Source.ADVERTISEMENT, Match.UNKNOWN, true, -57);
        seen = seen.merge(connectable);
        assertEquals(Match.COMMAND_SERVICE, seen.match);
        assertEquals(Integer.valueOf(-57), seen.rssi);
        assertTrue(seen.connectable);
        assertTrue(seen.merge(broadcast).connectable);
        assertTrue(connectable.merge(broadcast).connectable);
    }

    @Test public void systemGattConnectionRemainsUsableAlongsideNonconnectableAdvertisement() {
        Discovery connected = new Discovery(ADDRESS, null, Source.CONNECTED, Match.UNKNOWN, true, null);
        Discovery beacon = new Discovery(ADDRESS, null, Source.ADVERTISEMENT, Match.COMMAND_SERVICE, false, -58);
        assertEquals(Match.COMMAND_SERVICE, connected.merge(beacon).match);
        assertTrue(connected.merge(beacon).connectable);
        assertTrue(beacon.merge(connected).connectable);
    }
}
