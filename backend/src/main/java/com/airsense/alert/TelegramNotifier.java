package com.airsense.alert;

import com.airsense.common.JsonSupport;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Sends alert messages through the Telegram Bot API. Disabled when no token or chat is set. */
@Component
public class TelegramNotifier {
  private final String token;
  private final String chatId;
  private final String apiBase;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  public TelegramNotifier(
      @Value("${airsense.alerts.telegram.bot-token:}") String token,
      @Value("${airsense.alerts.telegram.chat-id:}") String chatId,
      @Value("${airsense.alerts.telegram.api-base:https://api.telegram.org}") String apiBase) {
    this.token = token.trim();
    this.chatId = chatId.trim();
    this.apiBase = apiBase.replaceAll("/+$", "");
  }

  public boolean enabled() {
    return !token.isEmpty() && !chatId.isEmpty();
  }

  /**
   * Throws on any non-2xx answer. Error messages never include the request URI, because the bot
   * token is part of it.
   */
  public void send(String text) throws IOException, InterruptedException {
    String body =
        JsonSupport.MAPPER.writeValueAsString(
            Map.of("chat_id", chatId, "text", text, "disable_web_page_preview", true));
    var request =
        HttpRequest.newBuilder(URI.create(apiBase + "/bot" + token + "/sendMessage"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    HttpResponse<Void> response;
    try {
      response = http.send(request, HttpResponse.BodyHandlers.discarding());
    } catch (IOException e) {
      throw new IOException("Telegram request failed: " + e.getClass().getSimpleName());
    }
    if (response.statusCode() / 100 != 2) {
      throw new IOException("Telegram answered HTTP " + response.statusCode());
    }
  }
}
