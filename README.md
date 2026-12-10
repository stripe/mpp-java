# mpp-java

Java SDK for the [**Machine Payments Protocol**](https://mpp.dev)

> **Note:** This is an experimental SDK and the API is subject to change.

[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

## Installation

### Gradle

```groovy
implementation 'com.stripe:mpp-java:0.1.7'
```

### Maven

```xml
<dependency>
    <groupId>com.stripe</groupId>
    <artifactId>mpp-java</artifactId>
    <version>0.1.7</version>
</dependency>
```

## Breaking change: custom Tempo memos

`TempoMethod.Builder.memo(...)` and `Method.memo()` have been removed. Remove these
configurations and overrides; clients use automatic challenge-bound attribution
memos. Direct Tempo verification rejects explicit memos in payment requests.

## Usage

### Testnet

```java
// Token contract address for the currency you accept
String currency = TempoDefaults.TESTNET_PATH_USD;

// Your server's realm — identifies this API in payment challenges
String realm = "api.example.com";

// Secret used to secure payment challenges
// https://mpp.dev/protocol/challenges#challenge-binding
String mppSecret = System.getenv("MPP_SECRET_KEY");

TempoMethod tempo = TempoMethod.of().testnet().build();
MppHandler mppHandler = Mpp.create(tempo, realm, mppSecret);

// In your HTTP handler: verify if MPP payment has been provided
VerifyResult result = mppHandler.charge(
    request.getHeader("Authorization"),
    ChargeRequest.of(tempo.chargeIntent(), "0.50", currency, "0xYourWalletAddress")
        .description("Paid endpoint")
);

if (result instanceof VerifyResult.Challenged) {
    response.setHeader("WWW-Authenticate",
        ((VerifyResult.Challenged) result).challenge().toWwwAuthenticate());
    response.setStatus(402);
} else {
    VerifyResult.Verified verified = (VerifyResult.Verified) result;
    response.setHeader("Payment-Receipt", verified.receipt().toPaymentReceipt());
    // serve your content
}
```

Test the endpoint using the [Tempo CLI](https://mpp.dev):

```sh
tempo request https://your-api.com/your-endpoint
```

### Tempo API relay

Delegate Moderato charge validation and broadcast to Tempo API by adding the server-side API key
to the method builder:

```java
TempoMethod tempo = TempoMethod.of()
    .testnet()
    .relay(System.getenv("TEMPO_API_KEY"))
    .build();
```

`MppHandler.charge(...)` validates immediately before broadcast. Applications that expose those
phases separately can use `validateCredential(...)` for a non-mutating pre-check and
`broadcastCredential(...)` when accepting the payment. Pass the same request body to both calls;
the latter always re-validates the credential and body digest before broadcasting.

For requests with a body, pass the exact body bytes (or the exact string received) through
`ChargeRequest.body(...)`. The SDK includes its RFC 9530 SHA-256 digest in the challenge and
rejects a credential if the retried body differs. Omitting the body indicates that the request
has no body; body presence and digest presence are checked fail-closed.

```java
byte[] requestBody = request.getInputStream().readAllBytes();
ChargeRequest charge = ChargeRequest
    .of(tempo.chargeIntent(), "0.50", currency, "0xYourWalletAddress")
    .description("Paid endpoint")
    .body(requestBody);
VerifyResult result = mppHandler.charge(request.getHeader("Authorization"), charge);
```

See the runnable [Tempo relay example](examples/tempo-relay).

### Mainnet

```java
// Token contract address for the currency you accept
String currency = TempoDefaults.MAINNET_USDC;

// Your server's realm — identifies this API in payment challenges
String realm = "api.example.com";

// Secret used to secure payment challenges
// https://mpp.dev/protocol/challenges#challenge-binding
String mppSecret = System.getenv("MPP_SECRET_KEY");

TempoMethod tempo = TempoMethod.of().build(); // mainnet is the default
MppHandler mppHandler = Mpp.create(tempo, realm, mppSecret);

// In your HTTP handler: verify if MPP payment has been provided
VerifyResult result = mppHandler.charge(
    request.getHeader("Authorization"),
    ChargeRequest.of(tempo.chargeIntent(), "0.50", currency, "0xYourWalletAddress")
        .description("Paid endpoint")
);

if (result instanceof VerifyResult.Challenged) {
    response.setHeader("WWW-Authenticate",
        ((VerifyResult.Challenged) result).challenge().toWwwAuthenticate());
    response.setStatus(402);
} else {
    VerifyResult.Verified verified = (VerifyResult.Verified) result;
    response.setHeader("Payment-Receipt", verified.receipt().toPaymentReceipt());
    // serve your content
}
```

### Replay protection

The server "claims" on-chain transaction hashes in a `Store` when they are presented by the client so the same payment cannot be redeemed twice. The SDK ships with an in-memory `Store` by default which is suitable for development/single-process use, but will not work in serverless or multi-server environments.

Redis or another atomic, durable store is recommended in production.

```java
TempoMethod tempo = TempoMethod.of()
    .store(key -> redis.setnx(key, "1") == 1)  // shared across every instance
    .build();
```

The Tempo Relay performs its own replay protection.

## Releasing

### Release environment setup

The Publish workflow uses GitHub's `release` environment. Before pushing the next release
tag, coordinate with the release owners to:

1. Create the `release` environment. Restrict deployments to version tags (`v[0-9]*`) and
   protect creation and updates of `v*` tags. Confirm the required protection settings with
   Security. The `stripe-java` repository uses this environment and tag pattern.
2. Add these **environment secrets**, using the same names as `stripe-java`:
   `GPG_SIGNING_PRIVKEY`, `GPG_SIGNING_PASSPHRASE`, `NEXUS_USERNAME`, and
   `NEXUS_PASSWORD`. The `NEXUS_*` values authenticate publication to Sonatype Central.
3. Add `GPG_SIGNING_KEYID` as an environment **variable**; it is a public key identifier.
4. Remove these repository secrets:
   `GPG_SIGNING_PRIVKEY`, `GPG_SIGNING_PASSPHRASE`, `GPG_SIGNING_KEYID`,
   `NEXUS_USERNAME`, and `NEXUS_PASSWORD`. GitHub can fall back to repository secrets
   when an environment secret with the same name is absent. The workflow cannot verify
   secret scope, so moving the workflow alone does not remove repository-level exposure.

The workflow checks that release configuration is present. Coordinate the cutover before
the next release.

1. Create a release branch and update `VERSION_NAME` in `gradle.properties` and the version references in this README.
2. Open a PR and let CI pass.
3. Merge the PR to `main`.
4. Tag the merge commit and push the tag:
   ```sh
   git checkout main && git pull
   git tag v<version>
   git push origin v<version>
   ```
5. The [Publish workflow](.github/workflows/publish.yml) will automatically build, test across Java 11/17/21, and publish to Maven Central.
6. Verify the artifact appears on [Maven Central](https://central.sonatype.com/artifact/com.stripe/mpp-java).
