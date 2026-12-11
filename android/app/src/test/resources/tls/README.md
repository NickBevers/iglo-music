# Test TLS keys

These keystores hold two self-signed certificates and their private keys.
They are test fixtures for loopback JVM tests only. Never use them for a
library service. The password is `testonly`. The certificates use a DNS
name that differs from the loopback address so the test exercises pinning.

`go-library-cert.pem` is a public certificate made by the Go library
service. `LibraryTlsTest` verifies that Android matches the Go service's
SPKI fingerprint for this certificate.

```text
4BC6 F44F B52B 6469 6E92 C1E9 EB4E 9842 AB65 CC07 339F EFE1 4968 75DB E101 93FE
```

Run this with JDK 17 keytool to make a fixture. Use a distinct keystore
name for the second key. Update the expected SPKI fingerprint if you
replace `library.p12`.

```sh
keytool -genkeypair -alias library -keyalg EC -groupname secp256r1 \
  -dname 'CN=library.test' -startdate '2020/01/01 00:00:00' -validity 36500 \
  -storetype PKCS12 -keystore library.p12 -storepass testonly
```
