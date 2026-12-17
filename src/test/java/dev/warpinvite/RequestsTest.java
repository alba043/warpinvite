package dev.warpinvite;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class RequestsTest {
    private final Requests requests = new Requests();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID chris = UUID.randomUUID();

    @Test
    void tpaMovesTheSenderToTheRecipient() {
        var request = create(Requests.Direction.TPA);
        assertEquals(alice, request.mover());
        assertEquals(bob, request.anchor());
    }

    @Test
    void tpahereMovesTheRecipientToTheSender() {
        var request = create(Requests.Direction.TPAHERE);
        assertEquals(bob, request.mover());
        assertEquals(alice, request.anchor());
    }

    @Test
    void expiryRejectsRepliesAtTheDeadlineAndRemovesTheRequest() {
        var request = create(Requests.Direction.TPA);
        assertEquals(List.of(request), requests.matching(bob, null, 45_009));
        assertEquals(List.of(), requests.matching(bob, null, 45_010));
        assertEquals(List.of(request), requests.expire(45_010));
        assertNull(requests.outgoing(alice));
        assertTrue(requests.expire(99_000).isEmpty());
    }

    @Test
    void unnamedReplyReturnsAllMatchingRequestsWithoutConsumingEither() {
        var first = create(Requests.Direction.TPA);
        var second = requests.create(chris, "Chris", bob, "Bob", Requests.Direction.TPAHERE, 10, 45_000);
        assertEquals(List.of(first, second), requests.matching(bob, null, 10));
        assertEquals(List.of(first), requests.matching(bob, "ALICE", 10));
        assertEquals(List.of(second), requests.matching(bob, "chris", 10));
        assertEquals(List.of(first, second), requests.incoming(bob));
    }

    @Test
    void staleClickCannotMatchOrConsumeReplacementAndOtherRecipientsCannotUseIt() {
        var old = create(Requests.Direction.TPA);
        assertTrue(requests.consume(old));
        var replacement = create(Requests.Direction.TPAHERE);
        assertTrue(requests.matching(bob, "#" + old.id(), 11).isEmpty());
        assertFalse(requests.consume(old));
        assertTrue(requests.matching(chris, "#" + replacement.id(), 11).isEmpty());
        assertEquals(List.of(replacement), requests.matching(bob, "#" + replacement.id(), 11));
        assertTrue(requests.consume(replacement));
        assertFalse(requests.consume(replacement));
    }

    @Test
    void onlyOnePendingRequestPerSender() {
        var request = create(Requests.Direction.TPA);
        assertThrows(IllegalStateException.class, () -> create(Requests.Direction.TPAHERE));
        assertSame(request, requests.outgoing(alice));
    }

    private Requests.Request create(Requests.Direction direction) {
        return requests.create(alice, "Alice", bob, "Bob", direction, 10, 45_000);
    }
}
