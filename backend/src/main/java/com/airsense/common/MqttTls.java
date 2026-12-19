package com.airsense.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;

public final class MqttTls {
  private MqttTls() {}

  private static Certificate certificate(Path file) throws IOException, GeneralSecurityException {
    try (var input = Files.newInputStream(file)) {
      return CertificateFactory.getInstance("X.509").generateCertificate(input);
    }
  }

  public static MqttConnectOptions options(String uri, String directory) {
    if (!uri.startsWith("ssl://")) {
      throw new IllegalArgumentException("MQTT requires ssl://");
    }
    try {
      var dir = Path.of(directory);
      var trust = KeyStore.getInstance("PKCS12");
      trust.load(null, null);
      trust.setCertificateEntry("ca", certificate(dir.resolve("ca.crt")));
      var tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      tm.init(trust);

      var pem =
          Files.readString(dir.resolve("client.key"))
              .replace("-----BEGIN PRIVATE KEY-----", "")
              .replace("-----END PRIVATE KEY-----", "");
      var key =
          KeyFactory.getInstance("EC")
              .generatePrivate(new PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(pem)));
      var keys = KeyStore.getInstance("PKCS12");
      keys.load(null, null);
      keys.setKeyEntry(
          "client", key, new char[0], new Certificate[] {certificate(dir.resolve("client.crt"))});
      var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
      km.init(keys, new char[0]);
      var context = SSLContext.getInstance("TLS");
      context.init(km.getKeyManagers(), tm.getTrustManagers(), null);
      var options = new MqttConnectOptions();
      options.setSocketFactory(context.getSocketFactory());
      options.setHttpsHostnameVerificationEnabled(true);
      return options;
    } catch (IOException | GeneralSecurityException e) {
      throw new IllegalStateException("Cannot load MQTT client credentials from " + directory, e);
    }
  }
}
