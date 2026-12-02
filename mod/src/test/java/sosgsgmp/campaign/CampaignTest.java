package sosgsgmp.campaign;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import sosgsgmp.setup.TitlesMode;

class CampaignTest {

    private static final Campaign COOP = new Campaign(7, "Jamtopia", 3, "normal",
            List.of(new Campaign.Player(10, "Ann", 0), new Campaign.Player(11, "Bob", 1), new Campaign.Player(12, "Cid", 2)),
            TitlesMode.NONE, true);

    /** Spec §5 Co-op: a player of the campaign who joins its running game again takes their new PC; anyone else is added. */
    @Test
    void aCoopJoinMovesAReturningPlayerToTheirNewPcAndAddsANewOne() {
        Campaign back = COOP.coopJoining(12, "Cid", 3);
        assertEquals(List.of(new Campaign.Player(10, "Ann", 0), new Campaign.Player(11, "Bob", 1), new Campaign.Player(12, "Cid", 3)),
                back.players());
        Campaign added = back.coopJoining(13, "Dan", 4);
        assertEquals(new Campaign.Player(13, "Dan", 4), added.players().get(3));
        assertEquals(COOP.id(), added.id());
        assertEquals(true, added.coop());
        assertThrows(IllegalStateException.class, () -> CampaignStoreTest.CAMPAIGN_FOR_TESTS.coopJoining(13, "Dan", 4),
                "a campaign with cities of its own takes a player through a restart");
    }
}
