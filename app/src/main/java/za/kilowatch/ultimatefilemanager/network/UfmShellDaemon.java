package za.kilowatch.ultimatefilemanager.network;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lightweight Shizuku-style UID-2000 loopback shell daemon launched once via
 * `CLASSPATH=<apk> app_process /system/bin za.kilowatch.ultimatefilemanager.network.UfmShellDaemon`.
 *
 * After startup, UFM immediately closes the Wireless Debugging ADB connection so Android
 * dismisses the "Wireless debugging connected" notification and never spams it again.
 * All subsequent elevated operations communicate over loopback (127.0.0.1) authenticated
 * with a per-session 256-bit SecureRandom token.
 *
 * Pure JDK only (no Android framework calls) so startup in app_process takes ~150 ms.
 */
public final class UfmShellDaemon {

    private static final int HEADER_TIMEOUT_MS = 30_000;
    private static final int MAX_HEADER_LINE_BYTES = 1024 * 1024; // 1 MB max command line
    private static final int MAX_TEXT_OUTPUT_BYTES = 16 * 1024 * 1024; // 16 MB safety cap
    private static final int TEXT_CMD_TIMEOUT_SEC = 30;
    private static final int STREAM_IN_FINISH_TIMEOUT_SEC = 60;
    private static final int STREAM_BUF_SIZE = 32 * 1024;

    private UfmShellDaemon() {}

    public static void main(String[] args) {
        if (args == null || args.length < 2) {
            System.exit(1);
            return;
        }
        File tokenFile = new File(args[0]);
        File portFile = new File(args[1]);
        byte[] tokenBytes = readAndDeleteToken(tokenFile);
        if (tokenBytes == null || tokenBytes.length < 16) {
            System.exit(2);
            return;
        }

        AtomicBoolean shutdown = new AtomicBoolean(false);
        ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "ufm-daemon-worker");
            t.setDaemon(true);
            return t;
        });

        try (ServerSocket server = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))) {
            writePortFileAtomically(portFile, server.getLocalPort());
            while (!shutdown.get()) {
                Socket client;
                try {
                    client = server.accept();
                } catch (IOException e) {
                    if (shutdown.get() || server.isClosed()) {
                        break;
                    }
                    continue;
                }
                pool.execute(() -> handleClient(client, tokenBytes, server, shutdown));
            }
        } catch (Throwable t) {
            System.exit(3);
        } finally {
            pool.shutdownNow();
        }
    }

    private static byte[] readAndDeleteToken(File tokenFile) {
        try (FileInputStream fis = new FileInputStream(tokenFile)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            int n;
            while ((n = fis.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            String token = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
            return token.getBytes(StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        } finally {
            // Always unlink token file immediately so it never lingers on disk
            //noinspection ResultOfMethodCallIgnored
            tokenFile.delete();
        }
    }

    private static void writePortFileAtomically(File portFile, int port) throws IOException {
        File tmp = new File(portFile.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(Integer.toString(port).getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
        if (!tmp.renameTo(portFile)) {
            // Fallback direct write if rename fails
            try (FileOutputStream fos = new FileOutputStream(portFile)) {
                fos.write(Integer.toString(port).getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    private static void handleClient(
            Socket client,
            byte[] expectedToken,
            ServerSocket server,
            AtomicBoolean shutdown
    ) {
        try (Socket s = client) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(HEADER_TIMEOUT_MS);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();

            String authLine = readHeaderLine(in);
            if (authLine == null || !authLine.startsWith("AUTH ")) {
                return;
            }
            byte[] provided = authLine.substring(5).getBytes(StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(provided, expectedToken)) {
                return;
            }

            String cmdLine = readHeaderLine(in);
            if (cmdLine == null) {
                return;
            }

            if ("PING".equals(cmdLine)) {
                out.write("PONG\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                return;
            }

            if ("SHUTDOWN".equals(cmdLine)) {
                out.write("BYE\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                shutdown.set(true);
                try {
                    server.close();
                } catch (IOException ignored) {
                }
                System.exit(0);
                return;
            }

            if (cmdLine.startsWith("EXEC_TEXT ")) {
                String command = decodeBase64(cmdLine.substring("EXEC_TEXT ".length()));
                if (command != null) {
                    handleExecText(command, out);
                }
                return;
            }

            if (cmdLine.startsWith("EXEC_STREAM_OUT ")) {
                String command = decodeBase64(cmdLine.substring("EXEC_STREAM_OUT ".length()));
                if (command != null) {
                    s.setSoTimeout(0);
                    handleExecStreamOut(command, out);
                }
                return;
            }

            if (cmdLine.startsWith("EXEC_STREAM_IN ")) {
                String command = decodeBase64(cmdLine.substring("EXEC_STREAM_IN ".length()));
                if (command != null) {
                    s.setSoTimeout(0);
                    handleExecStreamIn(command, in, out);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void handleExecText(String command, OutputStream out) throws IOException {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("sh", "-c", command);
            pb.redirectErrorStream(true);
            process = pb.start();
            try {
                process.getOutputStream().close();
            } catch (IOException ignored) {
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            InputStream procIn = process.getInputStream();
            int n;
            int total = 0;
            while ((n = procIn.read(buf)) != -1) {
                if (total < MAX_TEXT_OUTPUT_BYTES) {
                    int allowed = Math.min(n, MAX_TEXT_OUTPUT_BYTES - total);
                    baos.write(buf, 0, allowed);
                    total += allowed;
                }
            }

            int exitCode;
            try {
                boolean finished = process.waitFor(TEXT_CMD_TIMEOUT_SEC, TimeUnit.SECONDS);
                exitCode = finished ? process.exitValue() : -1;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                exitCode = -1;
            }

            byte[] payload = baos.toByteArray();
            DataOutputStream dos = new DataOutputStream(out);
            dos.writeInt(exitCode);
            dos.writeInt(payload.length);
            dos.write(payload);
            dos.flush();
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    private static void handleExecStreamOut(String command, OutputStream out) throws IOException {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("sh", "-c", command);
            pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
            process = pb.start();
            try {
                process.getOutputStream().close();
            } catch (IOException ignored) {
            }

            out.write("OK\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            byte[] buf = new byte[STREAM_BUF_SIZE];
            InputStream procIn = process.getInputStream();
            int n;
            while ((n = procIn.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
            try {
                process.waitFor(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    private static void handleExecStreamIn(String command, InputStream in, OutputStream out) throws IOException {
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("sh", "-c", command);
            pb.redirectOutput(ProcessBuilder.Redirect.to(new File("/dev/null")));
            pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
            process = pb.start();

            out.write("OK\n".getBytes(StandardCharsets.UTF_8));
            out.flush();

            byte[] buf = new byte[STREAM_BUF_SIZE];
            OutputStream procOut = process.getOutputStream();
            int n;
            while ((n = in.read(buf)) != -1) {
                procOut.write(buf, 0, n);
            }
            procOut.flush();
            procOut.close();

            int exitCode = 1;
            try {
                boolean finished = process.waitFor(STREAM_IN_FINISH_TIMEOUT_SEC, TimeUnit.SECONDS);
                if (finished) {
                    exitCode = process.exitValue();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            out.write(exitCode == 0 ? 0 : 1);
            out.flush();
        } finally {
            if (process != null) {
                process.destroyForcibly();
            }
        }
    }

    private static String readHeaderLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                byte[] bytes = baos.toByteArray();
                int len = bytes.length;
                if (len > 0 && bytes[len - 1] == '\r') {
                    len--;
                }
                return new String(bytes, 0, len, StandardCharsets.UTF_8);
            }
            if (baos.size() >= MAX_HEADER_LINE_BYTES) {
                return null;
            }
            baos.write(b);
        }
        return null;
    }

    private static String decodeBase64(String b64) {
        try {
            byte[] decoded = Base64.getDecoder().decode(b64.trim());
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
