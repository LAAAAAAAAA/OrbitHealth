package io.github.xleaptic;

import io.github.xleaptic.protocol.Gesture;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/** One phone-selected desktop. Network reads and writes never run on the caller thread. */
final class PcRelay {
    static final int PORT = 48190;
    private static final int TIMEOUT_MS = 5000;
    private final Executor main;
    private final Consumer<String> status;
    private Connection current;
    private long revision;

    PcRelay(Executor main, Consumer<String> status) {
        this.main = main;
        this.status = status;
    }

    synchronized void connect(String host, String code) {
        if (current != null) current.close();
        Connection next = new Connection();
        current = next;
        publish("正在连接电脑…");
        start("pc-relay-read", () -> next.open(host, code));
    }

    synchronized void disconnect() {
        if (current != null) current.close();
        current = null;
        publish("局域网转发已关闭");
    }

    synchronized boolean send(Gesture gesture) {
        if (current == null || !current.ready) return false;
        if (current.pending.offer(gesture)) return true;
        finish(current, "电脑连接拥堵，请重新连接");
        return false;
    }

    private synchronized void finish(Connection connection, String detail) {
        if (current != connection) return;
        connection.close();
        current = null;
        publish(detail);
    }

    private void publish(String detail) {
        long changed = ++revision;
        main.execute(() -> {
            synchronized (this) {
                if (changed == revision) status.accept(detail);
            }
        });
    }

    private static Thread start(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private final class Connection {
        final Socket socket = new Socket();
        final ArrayBlockingQueue<Gesture> pending = new ArrayBlockingQueue<>(8);
        Thread writer;
        boolean ready;

        void open(String host, String code) {
            try {
                socket.connect(new InetSocketAddress(host, PORT), TIMEOUT_MS);
                socket.setTcpNoDelay(true);
                OutputStream output = socket.getOutputStream();
                InputStream input = socket.getInputStream();
                output.write(("XLEAPTIC/1 " + code + "\n").getBytes(StandardCharsets.US_ASCII));
                String reply = readReply(input);
                if (!reply.equals("OK")) {
                    throw new IOException(reply.startsWith("ERR ") ? "电脑拒绝配对：" + reply.substring(4)
                            : "电脑返回了未知的配对应答");
                }
                synchronized (PcRelay.this) {
                    if (current != this) return;
                    ready = true;
                    writer = start("pc-relay-write", () -> writeGestures(output));
                    publish("已连接电脑 " + host);
                }
                // The server sends no additional data. A graceful close is observable even while idle.
                socket.setSoTimeout(0);
                if (input.read() == -1) finish(this, "电脑已断开，请重新连接");
                else finish(this, "电脑发送了未知数据，请重新连接");
            } catch (IOException | SecurityException error) {
                finish(this, "局域网连接失败：" + error.getMessage());
            }
        }

        String readReply(InputStream input) throws IOException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
            StringBuilder line = new StringBuilder();
            while (line.length() <= 128) {
                long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remaining <= 0) throw new SocketTimeoutException("等待配对应答超时");
                socket.setSoTimeout((int)remaining);
                int c = input.read();
                if (c == '\n') return line.toString();
                if (c == -1) throw new EOFException("电脑在配对前断开连接");
                if (c < 32 || c > 126) throw new IOException("配对应答包含无效字符");
                line.append((char)c);
            }
            throw new IOException("配对应答过长");
        }

        void writeGestures(OutputStream output) {
            try {
                while (!socket.isClosed())
                    output.write((wireName(pending.take()) + "\n").getBytes(StandardCharsets.US_ASCII));
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (IOException error) {
                finish(this, "发送手势失败：" + error.getMessage());
            }
        }

        void close() {
            try {
                socket.close();
            } catch (IOException error) {
                Logger.getLogger(PcRelay.class.getName()).log(Level.WARNING, "关闭电脑连接失败", error);
            } finally {
                if (writer != null) writer.interrupt();
            }
        }
    }

    private static String wireName(Gesture gesture) {
        switch (gesture) {
            case SWIPE_UP: return "swipe_up";
            case SWIPE_DOWN: return "swipe_down";
            case SINGLE_TAP: return "tap";
            case DOUBLE_TAP: return "double_tap";
            case TRIPLE_TAP: return "triple_tap";
            case LONG_PRESS: return "long_press";
            default: throw new AssertionError(gesture);
        }
    }
}
