# Shapes Example

This quickstart is written specifically for native Android apps that are written in Java and use [`HttpsUrlConnection`](https://developer.android.com/reference/javax/net/ssl/HttpsURLConnection) for making the API calls that you wish to protect with Approov. This quickstart provides a step-by-step example of integrating Approov into an app using a simple `Shapes` example that shows a geometric shape based on a request to an API backend that can be protected with Approov.

## WHAT YOU WILL NEED
* Access to a trial or paid Approov account
* The `approov` command line tool [installed](https://approov.io/docs/latest/approov-installation/) with access to your account
* [Android Studio](https://developer.android.com/studio) installed, in a version that supports Android Gradle plugin 8.9 (see the [compatibility table](https://developer.android.com/build/releases/gradle-plugin#android_gradle_plugin_and_android_studio_compatibility)). The Shapes app uses Android Gradle plugin 8.9.0 and Gradle 8.11.1, which require JDK 17.
* The contents of this repo

## RUNNING THE SHAPES APP WITHOUT APPROOV

Open the project in the `shapes-app` folder using `File->Open` in Android Studio. Run the app as follows:

![Run App](readme-images/run-app.png)

You will see the Shapes app:

<p>
    <img src="readme-images/app-startup.png" width="256" title="Shapes App Startup">
</p>

The protection meter at the top shows which checks the shapes endpoint makes. It follows the `shapes_url` in `res/values/strings.xml`, so it changes as you work through this guide.

Tap `Say hello` and you should see this:

<p>
    <img src="readme-images/hello-okay.png" width="256" title="Hello Okay">
</p>

This checks the connection by calling `https://shapes.approov.io/hello`. Now tap `Get shape` and you will see this (or a different shape):

<p>
    <img src="readme-images/shapes-good.png" width="256" title="Shapes Good">
</p>

This calls `https://shapes.approov.io/v1/shapes` to get the name of a random shape. This endpoint is protected with an API key that is built into the code, and therefore can be easily extracted from the app.

When a request fails, the card under the shape says why and what to check. Every result is also logged in `logcat` under the `Shapes` tag, as one line such as `Shapes GET /v3/shapes 400 token_missing <request ID>`. Include that line when you contact Approov support.

Every request also sends the header `X-Approov-Quickstart: quickstart-android-java-httpsurlconn`, so the Shapes API can count how many developers reach each step of this quickstart.

The subsequent steps of this guide show you how to provide better protection, either using an Approov Token or by migrating the API key to become an Approov managed secret.

## ADD THE APPROOV DEPENDENCY

The Approov integration is available via [`maven`](https://mvnrepository.com/repos/central). This allows inclusion into the project by simply specifying a dependency in the `gradle` files for the app. The `Maven` repository is already present in the gradle.build file so the only import you need to make is the actual service layer itself.

Add the `approov-service-httpsurlconn` dependency to the `dependencies` block of `shapes-app/app/build.gradle`, after `implementation 'androidx.appcompat:appcompat:1.4.1'` (line 40):

```
implementation("io.approov:service.httpsurlconn:3.7.0")
```

The service layer requires [core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring) and a minimum SDK version of 23. The Shapes app already sets `minSdkVersion 23`, `coreLibraryDesugaringEnabled true` and the `coreLibraryDesugaring 'com.android.tools:desugar_jdk_libs:2.1.4'` dependency in `app/build.gradle`, so no other change is necessary. If you add Approov to your own app, see [ADDING APPROOV SERVICE DEPENDENCY](README.md#adding-approov-service-dependency).

Make sure you do a Gradle sync (by selecting `Sync Now` in the banner at the top of the modified `.gradle` file) after making these changes.

Note that `approov-service-httpsurlconn` is actually an open source wrapper layer that allows you to easily use Approov with `HttpsUrlConnection`. This has a further dependency to the closed source Approov SDK itself.

## ENSURE THE SHAPES API IS ADDED

In order for Approov tokens to be generated for `shapes.approov.io` it is necessary to inform Approov about it:
```
approov api -add shapes.approov.io
```
Tokens for this domain will be automatically signed with the specific secret for this domain, rather than the normal one for your account.

## MODIFY THE APP TO USE APPROOV

The app code is in `shapes-app/app/src/main/java/io/approov/shapes`. In `ShapesApp.java`, uncomment the `ApproovService` import (line 23) and the Approov initialization (line 34):

```java
import io.approov.service.httpsurlconn.ApproovService;
...
        ApproovService.initialize(getApplicationContext(), "<enter-your-config-string-here>");
```

This initializes Approov when the app is first created. The Approov SDK needs a configuration string to identify the account associated with the app. It will have been provided in the Approov onboarding email (it will be something like `#123456#K/XPlLtfcwnWkzv99Wj5VmAxo4CrU267J1KlQyoz8Qo=`). Copy this into `ShapesApp.java`, replacing the text `<enter-your-config-string-here>`.

Next we need to use Approov when we make the request for the shapes. In `MainActivity.java`, uncomment the `ApproovService` import (line 30) and the `addApproov` call in `openShapes()` (line 117), just before the connection is made:

```java
import io.approov.service.httpsurlconn.ApproovService;
...
        // *** UNCOMMENT THE LINE BELOW FOR APPROOV ***
        ApproovService.addApproov(connection);

        connection.connect();
```

We pass the `HttpsUrlConnection` to the `ApproovService.addApproov` method and this automatically fetches an Approov token and adds it as a header to the request. It also pins the connection to the endpoint to ensure that no Man-in-the-Middle can eavesdrop on any communication being made.

Note that this method may throw an `ApproovException` (derived from `IOException`), for example an `ApproovNetworkException` if it is unable to fetch an Approov token due to no or poor Internet connectivity. In this case the user should be able to initiate a retry. Therefore the call should be in a `try-catch` block, possibly the same one as [`connect`](https://developer.android.com/reference/java/net/URLConnection.html#connect()) or reads of the body for a `GET`. In the Shapes app, `openShapes()` runs on a background thread, and the card shows any such exception as "Not sent".

You should also edit `shapes-app/app/src/main/res/values/strings.xml` to change `shapes_url` (line 4) to the `https://shapes.approov.io/v3/shapes/` endpoint that checks Approov tokens (as well as the API key built into the app):

```xml
    <string name="shapes_url">https://shapes.approov.io/v3/shapes/</string>
```

The protection meter now shows both the API key and Approov checks.

## ADD YOUR SIGNING CERTIFICATE TO APPROOV

In order for Approov to recognize the app as being valid, the local certificate used to sign the app needs to be added to Approov. The following assumes it is in PKCS12 format:

```
approov appsigncert -add ~/.android/debug.keystore -storePassword android -autoReg
```

This ensures that any app signed with the certificate used on your development machine will be recognized by Approov. See [Android App Signing Certificates](https://approov.io/docs/latest/approov-usage-documentation/#android-app-signing-certificates) if your keystore format is not recognized or if you have any issues adding the certificate.

> **IMPORTANT:** The addition takes up to 30 seconds to propagate across the Approov Cloud Infrastructure so don't try to run the app again before this time has elapsed.

## SHAPES APP WITH APPROOV API PROTECTION

Run the app and tap `Get shape`. You should now see this (or another shape), with the API key and Approov segments of the protection meter filled:

<p>
    <img src="readme-images/shapes-approov.png" width="256" title="Shapes With Approov">
</p>

This means that the app is getting a validly signed Approov token to present to the shapes endpoint.

> **NOTE:** Running the app on an emulator will not provide valid Approov tokens. You will need to force the device to always pass (see below).

## WHAT IF I DON'T GET SHAPES

If you don't get a valid shape, the card under the stage says why the request was rejected and what to check. For example, this is a request that reached the v3 endpoint without an Approov token:

<p>
    <img src="readme-images/shapes-token-missing.png" width="256" title="Shapes Token Missing">
</p>

Tap the copy button to copy the request ID, and include it if you contact Approov support. If Approov stopped the request before it was sent, the card says "Not sent" and shows the reason, such as a rejection with its ARC.

There are some things you can try. Remember this may be because the device you are using has some characteristics that cause rejection for the currently set [Security Policy](https://approov.io/docs/latest/approov-usage-documentation/#security-policies) on your account:

* Ensure that the version of the app you are running is signed with the correct certificate.
* Look at the [`logcat`](https://developer.android.com/studio/command-line/logcat) output from the device. Information about any Approov token fetched or an error is output at the `DEBUG` level. You can easily [check](https://approov.io/docs/latest/approov-usage-documentation/#loggable-tokens) the validity and find out any reason for a failure.
* Use `approov metrics` to see [Live Metrics](https://approov.io/docs/latest/approov-usage-documentation/#metrics-graphs) of the cause of failure.
* You can use a debugger or emulator and get valid Approov tokens on a specific device by ensuring you are [forcing a device ID to pass](https://approov.io/docs/latest/approov-usage-documentation/#forcing-a-device-id-to-pass). As a shortcut, you can use the `latest` as discussed so that the `device ID` doesn't need to be extracted from the logs or an Approov token.
* Also, you can use a debugger or Android emulator and get valid Approov tokens on any device if you [mark the signing certificate as being for development](https://approov.io/docs/latest/approov-usage-documentation/#development-app-signing-certificates).

## SHAPES APP WITH INSTALLATION MESSAGE SIGNING

This section shows how to add message signing as an additional layer of protection in addition to an Approov token.

The v5 endpoint checks the installation message signature only. If your app also sends an account message signature, the endpoint accepts it but does not check it. Account signatures use a secret that is private to your Approov account, and the Shapes server is shared by every account. A request that carries only an account signature is rejected.

1. Edit `shapes-app/app/src/main/res/values/strings.xml` to change `shapes_url` (line 4) to the `https://shapes.approov.io/v5/shapes/` endpoint. The v5 endpoint performs a message signature check in addition to the Approov token check.

```xml
    <string name="shapes_url">https://shapes.approov.io/v5/shapes/</string>
```

2. Uncomment the message signing import (line 26) and setup code (lines 37 to 40) in `ShapesApp.java`. This installs a service mutator in the `ApproovService`, and `addApproov` then adds the message signature to the request. It must come after `ApproovService.initialize`.

```java
import io.approov.service.httpsurlconn.ApproovDefaultMessageSigning;
...
        ApproovService.setServiceMutator(
                new ApproovDefaultMessageSigning()
                        .setDefaultFactory(ApproovDefaultMessageSigning.generateDefaultSignatureParametersFactory())
        );
```

3. Configure Approov to add the public message signing key to the Approov token. This key is used by the v5 endpoint to perform its message signature check.

```
approov policy -setInstallPubKey on
```

4. Build and run the app again and tap `Get shape`. You should see a shape, and all three segments of the protection meter filled: API key, Approov and Signature.

<p>
    <img src="readme-images/shapes-signed.png" width="256" title="Shapes With Message Signing">
</p>

This indicates that in addition to the app obtaining a validly signed Approov token, the message also has a valid signature. The v5 endpoint reports which signature it checked, and the meter fills the Signature segment only when the endpoint says the install signature was valid. If message signing is off for your account, you still get a shape, and the meter says that the requests are not signed.

## SHAPES APP WITH SECRETS PROTECTION

This section provides an illustration of an alternative option for Approov protection if you are not able to modify the backend to add an Approov Token check.

Firstly, revert any previous change to `shapes_url` in `res/values/strings.xml` (line 4), so it uses `https://shapes.approov.io/v1/shapes/` that simply checks for an API key. The value of `shapes_api_key` (line 5) should also be changed to `shapes_api_key_placeholder`, removing the actual API key out of the code:

```xml
    <string name="shapes_url">https://shapes.approov.io/v1/shapes/</string>
    <string name="shapes_api_key">shapes_api_key_placeholder</string>
```

You must inform Approov that it should map `shapes_api_key_placeholder` to `yXClypapWNHIifHUWmBIyPFAm` (the actual API key) in requests as follows:

```
approov secstrings -addKey shapes_api_key_placeholder -predefinedValue yXClypapWNHIifHUWmBIyPFAm
```

> Note that this command requires an [admin role](https://approov.io/docs/latest/approov-usage-documentation/#account-access-roles).

Next we need to inform Approov that it needs to substitute the placeholder value for the real API key on the `Api-Key` header. In `MainActivity.java`, keep the `ApproovService` import (line 30) and the `addApproov` call (line 117) from the steps above, and also uncomment the line in `openShapes()` (line 114):

```java
        // *** UNCOMMENT THE LINE BELOW FOR APPROOV USING SECRETS PROTECTION ***
        ApproovService.addSubstitutionHeader("Api-Key", null);

        // *** UNCOMMENT THE LINE BELOW FOR APPROOV ***
        ApproovService.addApproov(connection);
```

`addApproov` then substitutes the real API key for the placeholder on the `Api-Key` header of the request.

Build and run the app again and tap `Get shape`. You should now see this (or another shape):

<p>
    <img src="readme-images/shapes-good.png" width="256" title="Shapes Good">
</p>

This means that the app is able to access the API key, even though it is no longer embedded in the app configuration, and provide it to the shapes request.
