package ec.gob.sumak.gateway.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Sends a request line exactly as written, without any client side URI normalization. */
public final class RawHttp {
  private static final Pattern LENGTH = Pattern.compile("(?i)content-length: *(\\d+)");

  private RawHttp() {}

  /** Returns the complete response, including status line and headers. */
  public static String send(int port, String method, String target, String headers, String body) {
    try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(10_000);
      String request =
          method
              + " "
              + target
              + " HTTP/1.1\r\nHost: localhost\r\n"
              + headers
              + (headers.contains("Transfer-Encoding")
                  ? ""
                  : "Content-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n")
              + "\r\n"
              + body;
      socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();
      return read(socket.getInputStream(), "HEAD".equals(method));
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }

  /** Reads one response; the connection stays open so the server can discard unread bodies. */
  private static String read(InputStream input, boolean head) throws IOException {
    var response = new StringBuilder();
    var buffer = new byte[8192];
    int count;
    while ((count = input.read(buffer)) != -1) {
      response.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
      int end = response.indexOf("\r\n\r\n");
      if (end >= 0 && (head || complete(response.substring(0, end), response.substring(end + 4)))) {
        break;
      }
    }
    return response.toString();
  }

  private static boolean complete(String headers, String body) {
    var length = LENGTH.matcher(headers);
    if (length.find()) {
      return body.getBytes(StandardCharsets.UTF_8).length >= Integer.parseInt(length.group(1));
    }
    return !headers.toLowerCase(Locale.ROOT).contains("transfer-encoding: chunked")
        || body.endsWith("0\r\n\r\n");
  }

  public static int status(String response) {
    return Integer.parseInt(response.substring(9, 12));
  }
}
