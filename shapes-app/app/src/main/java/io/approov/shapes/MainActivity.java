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
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.IOException;
import java.net.URL;

import javax.net.ssl.HttpsURLConnection;

// *** UNCOMMENT THE LINE BELOW FOR APPROOV ***
//import io.approov.service.httpsurlconn.ApproovService;

public class MainActivity extends Activity implements ShapesRequest.Receiver {
    // Tells the Shapes API which quickstart sent the request
    private static final String QUICKSTART_HEADER = "X-Approov-Quickstart";
    private static final String QUICKSTART_ID = "quickstart-android-java-httpsurlconn";

    // the one request in flight, kept outside the activity; while it runs, taps on both buttons are ignored
    private final ShapesRequest requests = ShapesRequest.shared();

    private View statusView = null;
    private ImageView statusImageView = null;
    private TextView statusTextView = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // find controls
        statusView = findViewById(R.id.viewStatus);
        statusImageView = findViewById(R.id.imgStatus);
        statusTextView = findViewById(R.id.txtStatus);
        findViewById(R.id.btnConnectionCheck).setOnClickListener(view -> sayHello());
        findViewById(R.id.btnShapesCheck).setOnClickListener(view -> getShape());
        requests.attach(this);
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

        // *** UNCOMMENT THE LINE BELOW FOR APPROOV USING SECRETS PROTECTION ***
        //ApproovService.addSubstitutionHeader("Api-Key", null);

        // *** UNCOMMENT THE LINE BELOW FOR APPROOV ***
        //ApproovService.addApproov(connection);

        connection.connect();
        return connection;
    }

    @Override
    public void showLoading(boolean hello, String path) {
        statusView.setVisibility(View.INVISIBLE);
    }

    @Override
    public void showResult(String path, Outcome outcome) {
        int imgId;
        switch (outcome.graphic) {
            case HELLO: imgId = R.drawable.hello; break;
            case CIRCLE: imgId = R.drawable.circle; break;
            case SQUARE: imgId = R.drawable.square; break;
            case TRIANGLE: imgId = R.drawable.triangle; break;
            case RECTANGLE: imgId = R.drawable.rectangle; break;
            default: imgId = R.drawable.confused; break;
        }
        StringBuilder msg = new StringBuilder(outcome.pill).append(": ").append(outcome.title);
        if (outcome.body != null) msg.append("\n").append(outcome.body);
        if (outcome.hint != null) msg.append("\n").append(outcome.hint);
        statusImageView.setImageResource(imgId);
        statusTextView.setText(msg);
        statusView.setVisibility(View.VISIBLE);
    }
}
