package sosgsgmp.net;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class LobbyMemberTest {

    private static final long SELF = 76561198011635879L, BOB = 76561198199825583L;

    @Test
    void aMemberWhoEntersOrLeavesIsTheUserChanged() {
        assertEquals(BOB, LobbyMember.of(SELF, BOB, BOB));
        assertEquals(BOB, LobbyMember.of(SELF, BOB, 0));
    }

    /** The host's Steam log of 2026-11-29 (N6): its own ID as the user changed when its joining PC's game died. */
    @Test
    void aDisconnectThatNamesThisPcIsTheOtherMembers() {
        assertEquals(BOB, LobbyMember.of(SELF, SELF, BOB));
    }

    @Test
    void aChangeThatNamesOnlyThisPcIsNoMembers() {
        assertEquals(LobbyMember.NONE, LobbyMember.of(SELF, SELF, SELF));
        assertEquals(LobbyMember.NONE, LobbyMember.of(SELF, SELF, 0));
        assertEquals(LobbyMember.NONE, LobbyMember.of(SELF, 0, 0));
    }
}
