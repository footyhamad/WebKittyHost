package com.arabpixel.webkittyhost;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Minimal static file web server: enough for the PS4 browser to load WebKitty. */
public final class WebKittyServer {

    private static final Map<String, String> MIME = new HashMap<>();

    static {
        MIME.put("html", "text/html; charset=utf-8");
        MIME.put("htm", "text/html; charset=utf-8");
        MIME.put("js", "application/javascript; charset=utf-8");
        MIME.put("mjs", "application/javascript; charset=utf-8");
        MIME.put("css", "text/css; charset=utf-8");
        MIME.put("json", "application/json; charset=utf-8");
        MIME.put("webmanifest", "application/manifest+json; charset=utf-8");
        MIME.put("txt", "text/plain; charset=utf-8");
        MIME.put("md", "text/plain; charset=utf-8");
        MIME.put("png", "image/png");
        MIME.put("jpg", "image/jpeg");
        MIME.put("jpeg", "image/jpeg");
        MIME.put("gif", "image/gif");
        MIME.put("svg", "image/svg+xml");
        MIME.put("ico", "image/x-icon");
        MIME.put("wasm", "application/wasm");
        MIME.put("bin", "application/octet-stream");
        MIME.put("elf", "application/octet-stream");
        MIME.put("woff", "font/woff");
        MIME.put("woff2", "font/woff2");
        MIME.put("ttf", "font/ttf");
        MIME.put("otf", "font/otf");
        MIME.put("mp3", "audio/mpeg");
        MIME.put("ogg", "audio/ogg");
        MIME.put("mp4", "video/mp4");
        MIME.put("xml", "application/xml; charset=utf-8");
        MIME.put("map", "application/json; charset=utf-8");
        MIME.put("manifest", "text/cache-manifest");
    }

    private final File root;
    private final File customDir;
    private final int port;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private ServerSocket serverSocket;
    private Thread acceptThread;

    public WebKittyServer(File root, int port) {
        this.root = root;
        this.customDir = new File(root.getParentFile(), "custom");
        this.port = port;
    }

    public int getPort() {
        return port;
    }

    public boolean isRunning() {
        return running.get();
    }

    public void start() throws IOException {
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(port), 64);
        serverSocket = socket;
        running.set(true);
        acceptThread = new Thread(this::acceptLoop, "webkitty-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        Logs.add("Web server listening on port " + port);
    }

    public void stop() {
        running.set(false);
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }
        pool.shutdownNow();
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                final Socket client = serverSocket.accept();
                pool.execute(() -> handle(client));
            } catch (IOException e) {
                if (running.get()) {
                    Logs.add("Accept failed: " + e.getMessage());
                }
            }
        }
    }

    private void handle(Socket client) {
        try (Socket socket = client) {
            socket.setSoTimeout(15000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            // Drain headers.
            String header;
            while ((header = readLine(in)) != null && !header.isEmpty()) {
                // no request headers are needed for static hosting
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String target = parts[1];
            OutputStream out = socket.getOutputStream();
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                writeStatus(out, 405, "Method Not Allowed");
                return;
            }
            String rel = cleanPath(target);
            if (rel == null) {
                writeStatus(out, 400, "Bad Request");
                return;
            }
            File file;
            byte[] generated = null;
            if (rel.startsWith(Customs.VIRTUAL_PREFIX)) {
                // Custom payloads/HENs live beside the web root, not inside it.
                String name = rel.substring(Customs.VIRTUAL_PREFIX.length());
                Customs.Data data = Customs.load(customDir);
                file = (name.isEmpty() || name.indexOf('/') >= 0 || !Customs.hasFile(data, name))
                        ? null : new File(customDir, name);
            } else {
                file = resolve(rel);
                if (file != null && file.isFile()) {
                    if (rel.startsWith("includes/caches/manifest/") && rel.endsWith(".manifest")) {
                        Customs.Data data = Customs.load(customDir);
                        if (!data.isEmpty()) {
                            generated = Customs.patchManifest(readText(file), data).getBytes("UTF-8");
                        }
                    } else if (rel.equals("includes/js/payloadsList.js")) {
                        String extra = Customs.payloadsScript(Customs.load(customDir));
                        if (extra != null) {
                            generated = (readText(file) + extra).getBytes("UTF-8");
                        }
                    } else if (rel.equals("includes/js/HENs.js")) {
                        String extra = Customs.hensScript(Customs.load(customDir));
                        if (extra != null) {
                            generated = (readText(file) + extra).getBytes("UTF-8");
                        }
                    }
                }
            }
            if (file == null || !file.isFile()) {
                Logs.add("404 " + target);
                writeStatus(out, 404, "Not Found");
                return;
            }
            long length = generated != null ? generated.length : file.length();
            String type = guessType(file.getName());
            String head = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + type + "\r\n"
                    + "Content-Length: " + length + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes("UTF-8"));
            if ("GET".equals(method)) {
                if (generated != null) {
                    out.write(generated);
                } else {
                    try (InputStream fileIn = new BufferedInputStream(new FileInputStream(file))) {
                        byte[] buffer = new byte[16384];
                        int read;
                        while ((read = fileIn.read(buffer)) > 0) {
                            out.write(buffer, 0, read);
                        }
                    }
                }
            }
            out.flush();
        } catch (Exception e) {
            Logs.add("Request error: " + e.getMessage());
        }
    }

    /** Turns a request target into a clean path relative to the web root. */
    private static String cleanPath(String target) {
        String path = target;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        try {
            path = URLDecoder.decode(path, "UTF-8");
        } catch (Exception e) {
            return null;
        }
        if (path.startsWith("/")) {
            path = path.substring(1);
        }
        if (path.isEmpty() || path.endsWith("/")) {
            path = path + "index.html";
        }
        return path;
    }

    private File resolve(String path) throws IOException {
        File file = new File(root, path);
        String rootPath = root.getCanonicalPath();
        String filePath = file.getCanonicalPath();
        if (!filePath.equals(rootPath) && !filePath.startsWith(rootPath + File.separator)) {
            return null;
        }
        return file;
    }

    private static String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), "UTF-8");
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                return sb.toString().trim();
            }
            if (c != '\r') {
                sb.append((char) c);
            }
            if (sb.length() > 8192) {
                break;
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void writeStatus(OutputStream out, int code, String message) throws IOException {
        String body = code + " " + message;
        String head = "HTTP/1.1 " + code + " " + message + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.getBytes("UTF-8").length + "\r\n"
                + "Connection: close\r\n\r\n" + body;
        out.write(head.getBytes("UTF-8"));
        out.flush();
    }

    private static String guessType(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "application/octet-stream";
        }
        String type = MIME.get(name.substring(dot + 1).toLowerCase(Locale.US));
        return type == null ? "application/octet-stream" : type;
    }

    /** Best-guess IPv4 address of this device on the local network. */
    public static String lanIp() {
        try {
            String fallback = null;
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(nif.getInetAddresses())) {
                    if (address.isLoopbackAddress() || address.getAddress().length != 4) {
                        continue;
                    }
                    String host = address.getHostAddress();
                    if (nif.getName() != null && nif.getName().startsWith("wlan")) {
                        return host;
                    }
                    if (fallback == null) {
                        fallback = host;
                    }
                }
            }
            if (fallback != null) {
                return fallback;
            }
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }
}
