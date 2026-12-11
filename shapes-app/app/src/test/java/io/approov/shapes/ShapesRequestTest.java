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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.SSLPeerUnverifiedException;

import io.approov.service.httpsurlconn.ApproovNetworkException;
import io.approov.service.httpsurlconn.ApproovRejectionException;

/**
 * Sends real HttpURLConnection requests to a socket server on this machine. The test thread plays the main thread:
 * results and the timeout run there.
 */
public class ShapesRequestTest {
    private static final String ID = "6e91b433-a320-444d-99fb-31a61410ed39";
    private static final String CIRCLE = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n"
            + "X-Request-ID: " + ID + "\r\n\r\n{\"shape\":\"Circle\",\"status\":\"Circle (api key protected)\"}";

    private final LinkedBlockingQueue<Runnable> mainThread = new LinkedBlockingQueue<>();
    private final List<String> logs = Collections.synchronizedList(new ArrayList<>());
    private ScheduledExecutorService timers;
    private ExecutorService background;

    private ShapesRequest requests(long timeoutMillis) {
        ShapesRequest.Poster poster = new ShapesRequest.Poster() {
            @Override
            public void post(Runnable r) {
                mainThread.add(r);
            }

            @Override
            public void postDelayed(Runnable r, long delayMillis) {
                timers.schedule(() -> mainThread.add(r), delayMillis, TimeUnit.MILLISECONDS);
            }
        };
        return new ShapesRequest(poster, background, logs::add, timeoutMillis);
    }

    // Opens a connection the way MainActivity does, with the app's headers
    private static ShapesRequest.Opener opener(final String url) {
        return () -> {
            HttpURLConnection connection = ShapesRequest.withTimeout((HttpURLConnection) new URL(url).openConnection());
            connection.setRequestMethod("GET");
            connection.addRequestProperty("Api-Key", "yXClypapWNHIifHUWmBIyPFAm");
            connection.addRequestProperty("X-Approov-Quickstart", "quickstart-android-java-httpsurlconn");
            connection.connect();
            return connection;
        };
    }

    // An opener that fails before anything is sent, as the Approov service layer or the TLS check can
    private static ShapesRequest.Opener failing(final IOException e) {
        return () -> {
            throw e;
        };
    }

    @Before
    public void setUp() {
        timers = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        background = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
    }

    @After
    public void tearDown() {
        timers.shutdownNow();
        background.shutdownNow();
    }

    private static final class Screen implements ShapesRequest.Receiver {
        final List<String> shown = new ArrayList<>();

        @Override
        public void showLoading(boolean hello, String path) {
            shown.add("loading " + path);
        }

        @Override
        public void showResult(String path, Outcome outcome) {
            shown.add(outcome.pill + " " + outcome.title);
        }
    }

    // Answers every connection with the given response, or never answers when it is null. It keeps the request
    // lines and headers it got, and notes when the app closes a connection.
    private static final class Server implements AutoCloseable {
        final ServerSocket socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        final AtomicInteger count = new AtomicInteger();
        final AtomicInteger closedByApp = new AtomicInteger();
        final List<String> headerLines = new CopyOnWriteArrayList<>();
        final List<Socket> open = new CopyOnWriteArrayList<>();

        Server(final String response) throws IOException {
            Thread thread = new Thread(() -> {
                while (true) {
                    try {
                        Socket s = socket.accept();
                        open.add(s);
                        count.incrementAndGet();
                        BufferedReader reader = new BufferedReader(
                                new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                        String line;
                        while ((line = reader.readLine()) != null && !line.isEmpty()) headerLines.add(line);
                        if (response == null) {
                            // wait for the app to give up and close the connection
                            Thread watcher = new Thread(() -> {
                                try {
                                    if (s.getInputStream().read() == -1) closedByApp.incrementAndGet();
                                } catch (IOException e) {
                                    closedByApp.incrementAndGet();
                                }
                            });
                            watcher.setDaemon(true);
                            watcher.start();
                            continue;
                        }
                        s.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8));
                        s.close();
                    } catch (IOException e) {
                        break;
                    }
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        String url(String path) {
            return "http://127.0.0.1:" + socket.getLocalPort() + path;
        }

        @Override
        public void close() throws IOException {
            socket.close();
            for (Socket s : open) s.close();
        }
    }

    // runs what reaches the main thread until the request is done
    private void runUntilDone(ShapesRequest requests) throws InterruptedException {
        while (requests.isBusy()) {
            Runnable r = mainThread.poll(5, TimeUnit.SECONDS);
            assertNotNull("no result within 5 seconds", r);
            r.run();
        }
    }

    @Test
    public void connectAndReadTimeoutsAre15Seconds() throws Exception {
        HttpURLConnection connection = ShapesRequest.withTimeout(
                (HttpURLConnection) new URL("https://shapes.approov.io/v1/shapes/").openConnection());
        assertEquals(15_000, connection.getConnectTimeout());
        assertEquals(15_000, connection.getReadTimeout());
        assertEquals(15_000, Outcome.TIMEOUT_SECONDS * 1000);
    }

    // A server that accepts the connection and never answers: the app gives up after the timeout, shows
    // "No response" and closes the connection.
    @Test
    public void stalledServerIsNoResponse() throws Exception {
        try (Server server = new Server(null)) {
            ShapesRequest requests = requests(1_000);
            Screen screen = new Screen();
            requests.attach(screen);
            long started = System.nanoTime();
            requests.start(server.url("/v1/shapes"), opener(server.url("/v1/shapes")), false);
            runUntilDone(requests);
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertTrue("waited " + waited + " ms", waited >= 900 && waited <= 3_000);
            assertEquals(Arrays.asList("loading /v1/shapes", "No response Couldn't reach the server"), screen.shown);
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes no-response - -"), logs);
            assertEquals(1, server.count.get());
            for (int i = 0; i < 50 && server.closedByApp.get() == 0; i++) Thread.sleep(50);
            assertEquals("the app closed the connection", 1, server.closedByApp.get());
        }
    }

    // The timeout covers the whole request. Here the opener stalls before it connects, as a slow Approov token
    // fetch in addApproov would, so no socket timeout applies yet: the app still gives up after the timeout.
    @Test
    public void slowRequestBeforeSendingIsNoResponse() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(1_000);
            final ShapesRequest.Opener normal = opener(server.url("/v1/shapes"));
            ShapesRequest.Opener slow = () -> {
                try {
                    Thread.sleep(3_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return normal.open();
            };
            long started = System.nanoTime();
            requests.start(server.url("/v1/shapes"), slow, false);
            runUntilDone(requests);
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertTrue("waited " + waited + " ms", waited >= 900 && waited <= 2_000);
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes no-response - -"), logs);
            // the late result is dropped, and no second line is logged
            Thread.sleep(2_500);
            Runnable late;
            while ((late = mainThread.poll()) != null) late.run();
            assertEquals(1, logs.size());
            assertTrue(!requests.isBusy());
        }
    }

    @Test
    public void socketTimeoutIsNoResponse() {
        Outcome o = Outcome.fromFailure(new SocketTimeoutException("Read timed out"));
        assertEquals("No response", o.pill);
        assertEquals("The request timed out after 15 seconds.", o.body);
    }

    @Test
    public void oneRequestAtATimeWithHeaders() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(15_000);
            Screen screen = new Screen();
            requests.attach(screen);
            requests.start(server.url("/v1/shapes/"), opener(server.url("/v1/shapes/")), false);
            requests.start(server.url("/v1/shapes/"), opener(server.url("/v1/shapes/")), false);
            requests.start(server.url("/hello"), opener(server.url("/hello")), true);
            assertTrue(requests.isBusy());
            runUntilDone(requests);
            assertEquals(Arrays.asList("loading /v1/shapes", "200 Circle"), screen.shown);
            assertEquals(1, server.count.get());
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes 200 - " + ID), logs);
            assertTrue(server.headerLines.toString(), server.headerLines.contains("GET /v1/shapes/ HTTP/1.1"));
            assertTrue(server.headerLines.toString(), server.headerLines.contains("Api-Key: yXClypapWNHIifHUWmBIyPFAm"));
            assertTrue(server.headerLines.toString(),
                    server.headerLines.contains("X-Approov-Quickstart: quickstart-android-java-httpsurlconn"));
        }
    }

    // HttpURLConnection gives a 400 body in the error stream: the body and the error object are still read.
    @Test
    public void rejectionBodyIsRead() throws Exception {
        String body = "{\"status\":\"missing approov token\",\"error\":{\"stage\":\"approov\",\"code\":\"token_missing\","
                + "\"reason\":\"the request has no Approov-Token header\",\"hint\":\"Add Approov.\",\"request_id\":\""
                + ID + "\"}}";
        try (Server server = new Server("HTTP/1.1 400 Bad Request\r\nContent-Type: application/json\r\n"
                + "Connection: close\r\n\r\n" + body)) {
            ShapesRequest requests = requests(15_000);
            Screen screen = new Screen();
            requests.attach(screen);
            requests.start(server.url("/v3/shapes/"), opener(server.url("/v3/shapes/")), false);
            runUntilDone(requests);
            assertEquals(Arrays.asList("loading /v3/shapes", "400 The request has no Approov-Token header"),
                    screen.shown);
            assertEquals(Collections.singletonList("Shapes GET /v3/shapes 400 token_missing " + ID), logs);
        }
    }

    // A rejection with no body at all has no error stream
    @Test
    public void rejectionWithoutBody() throws Exception {
        try (Server server = new Server("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n"
                + "X-Request-ID: " + ID + "\r\nConnection: close\r\n\r\n")) {
            final AtomicReference<Outcome> shown = new AtomicReference<>();
            ShapesRequest requests = requests(15_000);
            requests.attach(new ShapesRequest.Receiver() {
                @Override
                public void showLoading(boolean hello, String path) {
                }

                @Override
                public void showResult(String path, Outcome outcome) {
                    shown.set(outcome);
                }
            });
            requests.start(server.url("/v1/shapes"), opener(server.url("/v1/shapes")), false);
            runUntilDone(requests);
            assertEquals("403", shown.get().pill);
            assertEquals("Request rejected", shown.get().title);
            assertEquals(Outcome.HINT_NO_ERROR, shown.get().hint);
            assertEquals(ID, shown.get().requestId);
        }
    }

    @Test
    public void unauthorizedIsReadOnce() throws Exception {
        try (Server server = new Server("HTTP/1.1 401 Unauthorized\r\nContent-Type: text/plain\r\n"
                + "X-Request-ID: " + ID + "\r\nConnection: close\r\n\r\nno")) {
            ShapesRequest requests = requests(15_000);
            requests.start(server.url("/v1/shapes/"), opener(server.url("/v1/shapes/")), false);
            runUntilDone(requests);
            assertEquals(Collections.singletonList("Shapes GET /v1/shapes 401 - " + ID), logs);
            assertEquals(1, server.count.get());
        }
    }

    @Test
    public void helloIsPlainText() throws Exception {
        try (Server server = new Server("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\n"
                + "Hello, World!")) {
            ShapesRequest requests = requests(15_000);
            Screen screen = new Screen();
            requests.attach(screen);
            requests.start(server.url("/hello"), opener(server.url("/hello")), true);
            runUntilDone(requests);
            assertEquals(Arrays.asList("loading /hello", "200 Connected"), screen.shown);
            assertTrue(server.headerLines.toString(),
                    server.headerLines.contains("X-Approov-Quickstart: quickstart-android-java-httpsurlconn"));
        }
    }

    @Test
    public void charsetComesFromContentType() {
        assertEquals("ISO-8859-1", ShapesRequest.charset("text/plain; charset=ISO-8859-1").name());
        assertEquals("UTF-8", ShapesRequest.charset("application/json").name());
        assertEquals("UTF-8", ShapesRequest.charset("text/plain; charset=nonsense").name());
        assertEquals("UTF-8", ShapesRequest.charset(null).name());
    }

    private Outcome failWith(IOException e) throws InterruptedException {
        final AtomicReference<Outcome> shown = new AtomicReference<>();
        ShapesRequest requests = requests(15_000);
        requests.attach(new ShapesRequest.Receiver() {
            @Override
            public void showLoading(boolean hello, String path) {
            }

            @Override
            public void showResult(String path, Outcome outcome) {
                shown.set(outcome);
            }
        });
        requests.start("https://shapes.approov.io/v3/shapes/", failing(e), false);
        runUntilDone(requests);
        return shown.get();
    }

    @Test
    public void unknownHostShowsThePlatformMessage() throws Exception {
        Outcome o = failWith(new UnknownHostException("Unable to resolve host \"shapes.approov.io\""));
        assertEquals("No response", o.pill);
        assertEquals("Unable to resolve host \"shapes.approov.io\"", o.body);
        assertEquals(Collections.singletonList("Shapes GET /v3/shapes no-response - -"), logs);
    }

    // The service layer pins the connection with a hostname verifier: HttpsURLConnection then fails the handshake
    @Test
    public void pinningFailureIsNotSent() throws Exception {
        Outcome o = failWith(new SSLPeerUnverifiedException("Hostname shapes.approov.io not verified"));
        assertEquals("Not sent", o.pill);
        assertEquals("The connection failed Approov's pinning check", o.title);
        assertEquals("Hostname shapes.approov.io not verified", o.body);
        assertEquals(Collections.singletonList("Shapes GET /v3/shapes not-sent - -"), logs);
    }

    // addApproov throws the service layer's exceptions, which are IOExceptions
    @Test
    public void approovRejectionIsNotSent() throws Exception {
        Outcome o = failWith(new ApproovRejectionException("fetchToken: REJECTED", "ABCDEFGHIJ", null));
        assertEquals("Not sent", o.pill);
        assertEquals("The device failed Approov's checks", o.title);
        assertEquals("ARC: ABCDEFGHIJ. Send the ARC to Approov support to find out why.", o.hint);
        assertNull(o.requestId);
    }

    @Test
    public void approovNetworkErrorIsNotSent() throws Exception {
        Outcome o = failWith(new ApproovNetworkException("fetchToken: NO_NETWORK"));
        assertEquals("Not sent", o.pill);
        assertEquals("Approov couldn't reach its service", o.title);
        assertEquals("fetchToken: NO_NETWORK", o.body);
    }

    // A dark mode switch while the request is in flight: the new activity shows the loading state, then the result.
    @Test
    public void resultReachesTheNewActivity() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(15_000);
            Screen old = new Screen();
            requests.attach(old);
            requests.start(server.url("/v1/shapes"), opener(server.url("/v1/shapes")), false);
            requests.detach(old);
            Screen recreated = new Screen();
            requests.attach(recreated);
            assertTrue(requests.isBusy());
            runUntilDone(requests);
            assertEquals(Collections.singletonList("loading /v1/shapes"), old.shown);
            assertEquals(Arrays.asList("loading /v1/shapes", "200 Circle"), recreated.shown);
        }
    }

    // The result comes back between onDestroy of the old activity and onCreate of the new one.
    @Test
    public void resultWaitsForTheNewActivity() throws Exception {
        try (Server server = new Server(CIRCLE)) {
            ShapesRequest requests = requests(15_000);
            Screen old = new Screen();
            requests.attach(old);
            requests.start(server.url("/v1/shapes"), opener(server.url("/v1/shapes")), false);
            requests.detach(old);
            runUntilDone(requests);
            Screen recreated = new Screen();
            requests.attach(recreated);
            assertEquals(Collections.singletonList("200 Circle"), recreated.shown);
            Screen later = new Screen();
            requests.attach(later);
            assertTrue(later.shown.isEmpty());
        }
    }
}
