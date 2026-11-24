// Saves or loads a Docker image through the engine's socket, so the build pod needs no docker CLI.
//   java LoadImage.java save <image> <file.tar>   a local image as a tar: the base image Jib starts from
//   java LoadImage.java load <file.tar>           the tar Jib built, for pods with pullPolicy Never
// Socket: $DOCKER_SOCKET, default /var/run/docker.sock.
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public class LoadImage {
  private static final Path SOCKET =
      Path.of(System.getenv().getOrDefault("DOCKER_SOCKET", "/var/run/docker.sock"));

  public static void main(String[] args) throws IOException {
    if (args.length == 3 && args[0].equals("save")) {
      save(args[1], Path.of(args[2]));
    } else if (args.length == 2 && args[0].equals("load")) {
      load(Path.of(args[1]));
    } else {
      System.err.println("usage: java LoadImage.java save <image> <file.tar> | load <file.tar>");
      System.exit(2);
    }
  }

  /** GET /images/{name}/get: the same tar as "docker save". */
  static void save(String image, Path target) throws IOException {
    if (!image.matches("[a-z0-9._/:@-]+")) throw new IllegalArgumentException("bad image name: " + image);
    try (SocketChannel socket = SocketChannel.open(UnixDomainSocketAddress.of(SOCKET))) {
      OutputStream out = Channels.newOutputStream(socket);
      InputStream in = Channels.newInputStream(socket);
      out.write(head("GET /images/" + image + "/get", null, -1));
      out.flush();
      expectOk(in, "save " + image);
      Path parent = target.toAbsolutePath().getParent();
      if (parent != null) Files.createDirectories(parent);
      Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
    }
    System.out.printf("Saved %s (%d MB)%n", image, Files.size(target) >> 20);
  }

  /** POST /images/load with a tar made by jib:buildTar. */
  static void load(Path tar) throws IOException {
    try (SocketChannel socket = SocketChannel.open(UnixDomainSocketAddress.of(SOCKET))) {
      OutputStream out = Channels.newOutputStream(socket);
      InputStream in = Channels.newInputStream(socket);
      out.write(head("POST /images/load?quiet=1", "application/x-tar", Files.size(tar)));
      Files.copy(tar, out);
      out.flush();
      expectOk(in, "load " + tar);
      String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      if (body.contains("\"error\"")) throw new IOException("load " + tar + ": " + body.strip());
      for (String line : body.split("\n")) {
        int i = line.indexOf("Loaded image");
        if (i >= 0) System.out.println(line.substring(i).replaceAll("(\\\\n)?\"}\\s*$", ""));
      }
    }
  }

  /** HTTP/1.0, so the engine answers without chunked encoding and closes the connection at the end. */
  private static byte[] head(String requestLine, String contentType, long length) {
    StringBuilder h = new StringBuilder(requestLine).append(" HTTP/1.0\r\nHost: docker\r\n");
    if (contentType != null) h.append("Content-Type: ").append(contentType).append("\r\n");
    if (length >= 0) h.append("Content-Length: ").append(length).append("\r\n");
    return h.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII);
  }

  /** Reads the status line and headers; on anything but 200, fails with the engine's message. */
  private static void expectOk(InputStream in, String what) throws IOException {
    ByteArrayOutputStream head = new ByteArrayOutputStream();
    String end = "\r\n\r\n";
    int matched = 0;
    while (matched < end.length()) {
      int b = in.read();
      if (b < 0) throw new IOException(what + ": the Docker engine closed the connection");
      head.write(b);
      matched = b == end.charAt(matched) ? matched + 1 : (b == '\r' ? 1 : 0);
    }
    String status = head.toString(StandardCharsets.US_ASCII).lines().findFirst().orElse("");
    String[] parts = status.split(" ", 3);
    if (parts.length < 2 || !parts[1].equals("200")) {
      String body = new String(in.readNBytes(2000), StandardCharsets.UTF_8).strip();
      throw new IOException(what + ": " + status + " " + body);
    }
  }
}
