import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.Base64;

public class ChatServer {
    static class Message {
        final long id;
        final String from;
        final String to;
        final String text;
        final long time;

        Message(long id, String from, String to, String text, long time) {
            this.id = id;
            this.from = from;
            this.to = to;
            this.text = text;
            this.time = time;
        }
    }

    private static final List<Message> MESSAGES = new ArrayList<>();
    private static final Set<String> USERS = ConcurrentHashMap.newKeySet();
    private static long nextId = 1;
    private static final Object LOCK = new Object();

    public static void main(String[] args) throws Exception {
        int port = 8080;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isEmpty()) {
            port = Integer.parseInt(envPort);
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/register", ChatServer::handleRegister);
        server.createContext("/api/send", ChatServer::handleSend);
        server.createContext("/api/poll", ChatServer::handlePoll);
        server.createContext("/api/users", ChatServer::handleUsers);
        server.createContext("/", ChatServer::handleRoot);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("LUMA chat server running on port " + port);
    }

    private static void handleRoot(HttpExchange ex) throws IOException {
        sendResponse(ex, 200, "LUMA chat server is running");
    }

    private static void handleRegister(HttpExchange ex) throws IOException {
        Map<String, String> params = parseParams(ex);
        String nick = params.get("nick");
        if (nick == null || !nick.matches("[\\p{L}\\p{N}_-]{2,20}")) {
            sendResponse(ex, 400, "ERROR bad nick");
            return;
        }
        USERS.add(nick);
        sendResponse(ex, 200, "OK");
    }

    private static void handleUsers(HttpExchange ex) throws IOException {
        List<String> list = new ArrayList<>(USERS);
        Collections.sort(list);
        StringBuilder sb = new StringBuilder();
        for (String n : list) sb.append(n).append('\n');
        sendResponse(ex, 200, sb.toString());
    }

    private static void handleSend(HttpExchange ex) throws IOException {
        Map<String, String> params = parseParams(ex);
        String from = params.get("from");
        String to = params.getOrDefault("to", "");
        String text = params.get("text");

        if (from == null || text == null || text.isEmpty()
                || text.length() > 1000) {
            sendResponse(ex, 400, "ERROR bad request");
            return;
        }
        if (!USERS.contains(from)) {
            sendResponse(ex, 400, "ERROR unknown user");
            return;
        }

        synchronized (LOCK) {
            Message m = new Message(
                    nextId++, from, to, text, System.currentTimeMillis());
            MESSAGES.add(m);
            if (MESSAGES.size() > 5000) MESSAGES.remove(0);
        }
        sendResponse(ex, 200, "OK");
    }

    private static void handlePoll(HttpExchange ex) throws IOException {
        Map<String, String> params = parseParams(ex);
        String nick = params.get("nick");
        long lastId = 0;
        try {
            lastId = Long.parseLong(params.getOrDefault("lastId", "0"));
        } catch (NumberFormatException ignored) {}

        if (nick == null || !USERS.contains(nick)) {
            sendResponse(ex, 400, "ERROR unknown user");
            return;
        }

        List<Message> newMessages = new ArrayList<>();
        synchronized (LOCK) {
            for (Message m : MESSAGES) {
                if (m.id <= lastId) continue;
                if (m.to.isEmpty()) {
                    newMessages.add(m);
                } else if (m.to.equals(nick) || m.from.equals(nick)) {
                    newMessages.add(m);
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append(newMessages.size()).append('\n');
        for (Message m : newMessages) {
            String b64 = Base64.getEncoder().encodeToString(
                    m.text.getBytes(StandardCharsets.UTF_8));
            sb.append(m.id).append('|')
              .append(m.from).append('|')
              .append(m.to).append('|')
              .append(m.time).append('|')
              .append(b64).append('\n');
        }
        sendResponse(ex, 200, sb.toString());
    }

    private static Map<String, String> parseParams(HttpExchange ex)
            throws IOException {
        Map<String, String> params = new HashMap<>();
        String query = ex.getRequestURI().getRawQuery();
        if (query != null) parseInto(params, query);

        if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
            byte[] body = readAll(ex.getRequestBody());
            parseInto(params, new String(body, StandardCharsets.UTF_8));
        }
        return params;
    }

    private static void parseInto(Map<String, String> params, String s) {
        if (s == null || s.isEmpty()) return;
        for (String pair : s.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String key = URLDecoder.decode(
                    pair.substring(0, eq), StandardCharsets.UTF_8);
            String val = URLDecoder.decode(
                    pair.substring(eq + 1), StandardCharsets.UTF_8);
            params.put(key, val);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        return out.toByteArray();
    }

    private static void sendResponse(HttpExchange ex, int code, String text)
            throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set(
                "Content-Type", "text/plain; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
