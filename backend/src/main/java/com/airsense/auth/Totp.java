package com.airsense.auth;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class Totp {
  private Totp() {}

  public static String code(byte[] key, long step) {
    try {
      Mac mac = Mac.getInstance("HmacSHA1");
      mac.init(new SecretKeySpec(key, "HmacSHA1"));
      byte[] bytes = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
      int offset = bytes[bytes.length - 1] & 15;
      int value = ByteBuffer.wrap(bytes).getInt(offset) & Integer.MAX_VALUE;
      return String.format(Locale.ROOT, "%06d", value % 1000000);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("TOTP provider unavailable", e);
    }
  }

  public static Path file(Path directory, String username) {
    return directory.resolve(
        HexFormat.of().formatHex(com.airsense.common.JsonSupport.hash(username)) + ".key");
  }

  static long verify(Path directory, String username, String otp, long now) {
    if (otp == null || !otp.matches("[0-9]{6}")) return -1;
    byte[] key;
    try {
      key = Files.readAllBytes(file(directory, username));
    } catch (java.io.IOException e) {
      return -1;
    }
    try {
      if (key.length != 20) return -1;
      long matched = -1;
      for (long step = now - 1; step <= now + 1; step++) {
        if (MessageDigest.isEqual(
            code(key, step).getBytes(StandardCharsets.US_ASCII),
            otp.getBytes(StandardCharsets.US_ASCII))) matched = step;
      }
      return matched;
    } finally {
      Arrays.fill(key, (byte) 0);
    }
  }
}
