package dev.warpinvite;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Requests {
    enum Direction { TPA, TPAHERE }

    record Request(UUID id, UUID sender, String senderName, UUID recipient, String recipientName,
                   Direction direction, long createdAt, long lifetimeMillis) {
        UUID mover() {
            return direction == Direction.TPA ? sender : recipient;
        }

        UUID anchor() {
            return direction == Direction.TPA ? recipient : sender;
        }

        boolean involves(UUID player) {
            return sender.equals(player) || recipient.equals(player);
        }

        boolean expired(long now) {
            return lifetimeMillis > 0 && now - createdAt >= lifetimeMillis;
        }
    }

    private final Map<UUID, Request> outgoing = new LinkedHashMap<>();

    Request create(UUID sender, String senderName, UUID recipient, String recipientName,
                   Direction direction, long now, long lifetimeMillis) {
        var request = new Request(UUID.randomUUID(), sender, senderName, recipient, recipientName,
                direction, now, lifetimeMillis);
        if (outgoing.putIfAbsent(sender, request) != null) {
            throw new IllegalStateException("Sender already has a pending request");
        }
        return request;
    }

    Request outgoing(UUID sender) {
        return outgoing.get(sender);
    }

    List<Request> incoming(UUID recipient) {
        return outgoing.values().stream().filter(request -> request.recipient().equals(recipient)).toList();
    }

    List<Request> matching(UUID recipient, String argument, long now) {
        return incoming(recipient).stream()
                .filter(request -> !request.expired(now))
                .filter(request -> argument == null || request.senderName().equalsIgnoreCase(argument)
                        || ("#" + request.id()).equals(argument))
                .toList();
    }

    List<Request> expire(long now) {
        var expired = new ArrayList<Request>();
        outgoing.values().removeIf(request -> {
            if (!request.expired(now)) {
                return false;
            }
            expired.add(request);
            return true;
        });
        return expired;
    }

    List<Request> involving(UUID player) {
        return outgoing.values().stream().filter(request -> request.involves(player)).toList();
    }

    boolean consume(Request request) {
        return outgoing.remove(request.sender(), request);
    }

    List<Request> drain() {
        var requests = List.copyOf(outgoing.values());
        outgoing.clear();
        return requests;
    }
}
