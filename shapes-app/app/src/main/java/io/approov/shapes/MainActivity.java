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

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.os.Bundle;

import java.io.IOException;
import java.net.URL;

import javax.net.ssl.HttpsURLConnection;

// *** STEP 6: UNCOMMENT THE LINE BELOW TO SEND REQUESTS THROUGH APPROOV ***
//import io.approov.service.httpsurlconn.ApproovService;

public class MainActivity extends Activity implements ShapesRequest.Receiver {
    // Tells the Shapes API which quickstart sent the request
    private static final String QUICKSTART_HEADER = "X-Approov-Quickstart";
    private static final String QUICKSTART_ID = "quickstart-android-java-httpsurlconn";

    private static final String STATE_OUTCOME = "outcome";
    private static final String STATE_INSTALL_SIGNATURE = "installSignature";

    // the one request in flight, kept outside the activity; while it runs, taps on both buttons are ignored
    private final ShapesRequest requests = ShapesRequest.shared();
    private ShapesScreen screen;

    // the last result, and message_signature.install from the last shape response, for the protection meter
    private Outcome lastOutcome;
    private String installSignature;

    @Override
    @SuppressWarnings("deprecation") // getSerializable, the only form on Android 12 and older
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // phones are portrait only; tablets turn freely
        if (getResources().getConfiguration().smallestScreenWidthDp < 600) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }
        setContentView(R.layout.activity_main);
        screen = new ShapesScreen(this, this::sayHello, this::getShape);

        // after a rotation or a switch to dark mode, show the last result again
        if (savedInstanceState != null) {
            lastOutcome = (Outcome) savedInstanceState.getSerializable(STATE_OUTCOME);
            installSignature = savedInstanceState.getString(STATE_INSTALL_SIGNATURE);
        }
        if (lastOutcome != null) screen.showOutcome(lastOutcome, false);
        requests.attach(this);
        showProtection();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putSerializable(STATE_OUTCOME, lastOutcome);
        outState.putString(STATE_INSTALL_SIGNATURE, installSignature);
    }

    @Override
    protected void onDestroy() {
        requests.detach(this);
        super.onDestroy();
    }

    // handle the hello connection check
    private void sayHello() {
        final String helloUrl = getResources().getString(R.string.hello_url);
        final String apiKey = getResources().getString(R.string.shapes_api_key);
        requests.start(helloUrl, () -> {
            // runs in a background thread to avoid blocking the UI thread
            URL url = new URL(helloUrl);
            HttpsURLConnection connection = ShapesRequest.withTimeout((HttpsURLConnection) url.openConnection());
            connection.setRequestMethod("GET");
            connection.addRequestProperty("Api-Key", apiKey);
            connection.addRequestProperty(QUICKSTART_HEADER, QUICKSTART_ID);
            connection.connect();
            return connection;
        }, true);
    }

    // handle getting shapes
    private void getShape() {
        final String shapesUrl = getResources().getString(R.string.shapes_url);
        final String apiKey = getResources().getString(R.string.shapes_api_key);
        requests.start(shapesUrl, () -> openShapes(shapesUrl, apiKey), false);
    }

    // Opens the shapes request. It runs in a background thread to avoid blocking the UI thread.
    private static HttpsURLConnection openShapes(String shapesUrl, String apiKey) throws IOException {
        URL url = new URL(shapesUrl);
        HttpsURLConnection connection = ShapesRequest.withTimeout((HttpsURLConnection) url.openConnection());
        connection.setRequestMethod("GET");
        connection.addRequestProperty("Api-Key", apiKey);
        connection.addRequestProperty(QUICKSTART_HEADER, QUICKSTART_ID);

        // *** STEP 9: UNCOMMENT THE LINE BELOW TO PROTECT THE API KEY ***
        //ApproovService.addSubstitutionHeader("Api-Key", null);

        // *** STEP 6: UNCOMMENT THE LINE BELOW TO SEND REQUESTS THROUGH APPROOV ***
        //ApproovService.addApproov(connection);

        connection.connect();
        return connection;
    }

    @Override
    public void showLoading(boolean hello, String path) {
        screen.showLoading(hello, path);
    }

    @Override
    public void showResult(String path, Outcome outcome) {
        lastOutcome = outcome;
        // a shape response says whether the API checked a message signature; a rejection leaves the meter as it was
        if (outcome.isShape) installSignature = outcome.installSignature;
        screen.showOutcome(outcome, true);
        showProtection();
    }

    // The protection meter follows the path of the shapes URL in strings.xml
    private void showProtection() {
        String path = Outcome.pathOf(getResources().getString(R.string.shapes_url));
        screen.showProtection(path, Protection.of(path, installSignature));
    }
}
