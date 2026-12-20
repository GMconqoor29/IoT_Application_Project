package com.airsense;

import static org.junit.jupiter.api.Assertions.*;

import com.airsense.auth.Totp;
import org.junit.jupiter.api.Test;

class TotpTest {
  @Test
  void standardVectorsWithSixDigits() {
    var key = "12345678901234567890".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    assertEquals("287082", Totp.code(key, 59 / 30));
    assertEquals("081804", Totp.code(key, 1111111109L / 30));
  }
}
