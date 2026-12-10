//
// MIT License
//
// Copyright (c) 2016-present, Critical Blue Ltd.
//
// Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files
// (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge,
// publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so,
// subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
// MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR
// ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH
// THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

package io.approov.shapes;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The one request in flight. It lives outside the activity, so a dark mode switch or a rotation neither loses the
 * result nor lets a second request start. Call it on the main thread only. The request itself runs on a background
 * thread, and its result comes back on the main thread.
 */
public final class ShapesRequest {

    /** The activity showing the requests. */
    public interface Receiver {
        void showLoading(boolean hello, String path);

        void showResult(String path, Outcome outcome);
    }

    /**
     * Opens the connection, adds the headers and connects. It runs on a background thread, so it may block, for
     * example while Approov fetches a token.
     */
    public interface Opener {
        HttpURLConnection open() throws IOException;
    }

    /** Runs code on the main thread, now or after a delay. */
    interface Poster {
        void post(Runnable r);

        void postDelayed(Runnable r, long delayMillis);
    }

    /** Writes the log line. */
    interface Logger {
        void log(String line);
    }

    /** The connect and read timeout of each connection, in milliseconds. */
    public static final int TIMEOUT_MILLIS = (int) (Outcome.TIMEOUT_SECONDS * 1000);

    /**
     * Sets the connect and read timeouts. The request as a whole also gives up after 15 seconds, so these only make
     * sure a connection that is given up on does not wait any longer.
     */
    public static <T extends HttpURLConnection> T withTimeout(T connection) {
        connection.setConnectTimeout(TIMEOUT_MILLIS);
        connection.setReadTimeout(TIMEOUT_MILLIS);
        return connection;
    }

    private static final class Loading {
        final boolean hello;
        final String path;
        // set on the background thread once the request is sent, so the timeout can close it
        volatile HttpURLConnection connection;
        // set on the main thread when the request has taken too long
        volatile boolean timedOut;

        Loading(boolean hello, String path) {
            this.hello = hello;
            this.path = path;
        }
    }

    private static ShapesRequest shared;

    /** The app's only instance, created on first use. */
    public static ShapesRequest shared() {
        if (shared == null) {
            final Handler main = new Handler(Looper.getMainLooper());
            Poster poster = new Poster() {
                @Override
                public void post(Runnable r) {
                    main.post(r);
                }

                @Override
                public void postDelayed(Runnable r, long delayMillis) {
                    main.postDelayed(r, delayMillis);
                }
            };
            ExecutorService background = Executors.newCachedThreadPool();
            shared = new ShapesRequest(poster, background, line -> Log.i("Shapes", line),
                    Outcome.TIMEOUT_SECONDS * 1000);
        }
        return shared;
    }

    private final Poster post;
    private final Executor background;
    private final Logger log;
    private final long timeoutMillis;

    private Loading loading;
    private Receiver receiver;
    // a result that came back while no activity was attached
    private String unreadPath;
    private Outcome unread;

    ShapesRequest(Poster post, Executor background, Logger log, long timeoutMillis) {
        this.post = post;
        this.background = background;
        this.log = log;
        this.timeoutMillis = timeoutMillis;
    }

    /** True while a request is in flight. */
    public boolean isBusy() {
        return loading != null;
    }

    /** Shows the request in flight, or a result that came back while the activity was being recreated. */
    public void attach(Receiver r) {
        receiver = r;
        if (loading != null) r.showLoading(loading.hello, loading.path);
        if (unread != null) {
            Outcome outcome = unread;
            unread = null;
            r.showResult(unreadPath, outcome);
        }
    }

    public void detach(Receiver r) {
        if (receiver == r) receiver = null;
    }

    /**
     * Sends a GET request on a background thread, unless a request is already in flight. It never retries. The
     * request gets 15 seconds in all, the Approov token fetch included: then the app shows "No response" and closes
     * the connection.
     *
     * @param url the URL the opener connects to, for the loading caption and the log line
     */
    public void start(String url, final Opener opener, final boolean hello) {
        if (isBusy()) return;
        final Loading current = new Loading(hello, Outcome.pathOf(url));
        loading = current;
        if (receiver != null) receiver.showLoading(hello, current.path);
        background.execute(() -> {
            final Outcome outcome = send(opener, hello, current);
            post.post(() -> finish(current, outcome));
        });
        post.postDelayed(() -> {
            if (loading != current) return;
            current.timedOut = true;
            finish(current, Outcome.timedOut());
            // closing the connection can touch the network, so it is not done on the main thread
            final HttpURLConnection connection = current.connection;
            if (connection != null) background.execute(connection::disconnect);
        }, timeoutMillis);
    }

    private void finish(Loading request, Outcome outcome) {
        // the response and the timeout can both arrive: only the first counts
        if (loading != request) return;
        loading = null;
        log.log(outcome.logLine(request.path));
        if (receiver != null) {
            receiver.showResult(request.path, outcome);
        } else {
            unreadPath = request.path;
            unread = outcome;
        }
    }

    // Runs on the background thread
    private static Outcome send(Opener opener, boolean hello, Loading current) {
        HttpURLConnection connection = null;
        try {
            connection = opener.open();
            current.connection = connection;
            // the app has already shown the timeout: close the connection without reading it
            if (current.timedOut) return Outcome.timedOut();
            return outcomeOf(connection, hello);
        } catch (IOException | RuntimeException e) {
            return Outcome.fromFailure(e);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /**
     * Reads a response with any status. HttpURLConnection gives the body of a response with a status of 400 or more
     * in the error stream, so it is read from there.
     */
    static Outcome outcomeOf(HttpURLConnection connection, boolean hello) throws IOException {
        int status = connection.getResponseCode();
        if (status < 0) throw new IOException("The response is not valid HTTP");
        InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String body = in != null ? read(in, charset(connection.getContentType())) : null;
        return Outcome.fromResponse(hello, status, body, connection.getHeaderField("X-Request-ID"));
    }

    private static String read(InputStream in, Charset charset) throws IOException {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) bytes.write(buffer, 0, n);
            return new String(bytes.toByteArray(), charset);
        } finally {
            in.close();
        }
    }

    // The charset parameter of the Content-Type header, else UTF-8
    static Charset charset(String contentType) {
        if (contentType != null) {
            for (String param : contentType.split(";")) {
                String p = param.trim();
                if (p.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                    try {
                        return Charset.forName(p.substring(8).replace("\"", "").trim());
                    } catch (IllegalArgumentException e) {
                        break;
                    }
                }
            }
        }
        return Charset.forName("UTF-8");
    }
}
