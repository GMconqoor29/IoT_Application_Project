package com.airsense.operations;

import java.sql.*;
import java.util.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Explicit offline administration: never invoked by application startup or MQTT. */
public final class Provision {
  public static void main(String[] args) throws Exception {
    if (args.length != 1 || !Set.of("admin", "viewer").contains(args[0]))
      throw new IllegalArgumentException(
          "Usage: Provision admin|viewer; provide DATABASE_URL, DATABASE_USER, DATABASE_PASSWORD, <ROLE>_USERNAME, <ROLE>_PASSWORD.");
    String role = args[0].toUpperCase(Locale.ROOT);
    String username = required(role + "_USERNAME").strip().toLowerCase(Locale.ROOT),
        password = required(role + "_PASSWORD");
    if (username.isEmpty()
        || username.length() > 128
        || password.length() < 12
        || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
      throw new IllegalArgumentException(
          "Use a username <=128 characters and password >=12 characters / <=72 UTF-8 bytes.");
    try (var connection =
            DriverManager.getConnection(
                required("DATABASE_URL"),
                required("DATABASE_USER"),
                required("DATABASE_PASSWORD"));
        var statement =
            connection.prepareStatement(
                "insert into users(id,username,password_hash,role) values(?,?,?,?)")) {
      statement.setObject(1, UUID.randomUUID());
      statement.setString(2, username);
      statement.setString(3, new BCryptPasswordEncoder(12).encode(password));
      statement.setString(4, role);
      statement.executeUpdate();
    }
    System.out.println(role + " created.");
  }

  private static String required(String key) {
    return Objects.requireNonNull(System.getenv(key), "Missing " + key);
  }
}
