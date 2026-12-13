package org.notwinterdust.portalweb.web;

import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;

public final class SseHub {
    private final CopyOnWriteArrayList<Client> clients = new CopyOnWriteArrayList<>();

    public Client register() {
        Client client = new Client(new LinkedBlockingQueue<>(500));
        clients.add(client);
        return client;
    }

    public void remove(Client client) {
        clients.remove(client);
    }

    public int count() {
        return clients.size();
    }

    public void send(String type, Object data) {
        String payload = Json.stringify(Map.of("type", type, "data", data));
        for (Client client : clients) {
            if (!client.queue.offer(payload)) {
                client.queue.poll();
                client.queue.offer(payload);
            }
        }
    }

    public void notification(String level, String message) {
        send("notification", Map.of("level", level, "message", message));
    }

    public record Client(BlockingQueue<String> queue) {
    }
}
