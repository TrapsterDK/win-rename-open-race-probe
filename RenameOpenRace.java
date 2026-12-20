import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Moves files into place the way Bazel does (Files.move with ATOMIC_MOVE) while another thread
 * opens each one through java.io, as Bazel's file system does, as soon as it exists.
 */
public class RenameOpenRace {
  public static void main(String[] args) throws Exception {
    int n = Integer.parseInt(args[1]);
    Path dir = Files.createDirectories(Path.of(args[0]));
    Path tmp = Files.createDirectories(dir.resolve("tmp"));
    Path out = Files.createDirectories(dir.resolve("out"));
    for (int i = 0; i < n; i++) {
      Files.writeString(tmp.resolve("f" + i), "contents " + i);
    }
    AtomicInteger sharingViolations = new AtomicInteger();
    AtomicInteger opened = new AtomicInteger();
    Thread reader =
        new Thread(
            () -> {
              for (int i = 0; i < n; i++) {
                java.io.File f = out.resolve("f" + i).toFile();
                long deadline = System.nanoTime() + 10_000_000_000L;
                while (!f.exists()) {
                  if (System.nanoTime() > deadline) {
                    System.out.println("timed out waiting for " + f);
                    System.exit(3);
                  }
                  Thread.onSpinWait();
                }
                for (int attempt = 0; ; attempt++) {
                  if (attempt == 100_000) {
                    System.out.println("gave up on " + f + " after " + attempt + " failed opens");
                    System.exit(2);
                  }
                  try (var in = new FileInputStream(f)) {
                    in.readAllBytes();
                    opened.incrementAndGet();
                    break;
                  } catch (FileNotFoundException e) {
                    if (sharingViolations.getAndIncrement() < 3) {
                      System.out.println("open failed: " + e.getMessage());
                    }
                  } catch (Exception e) {
                    throw new RuntimeException(e);
                  }
                }
              }
            });
    reader.start();
    for (int i = 0; i < n; i++) {
      Files.move(tmp.resolve("f" + i), out.resolve("f" + i), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
    reader.join();
    System.out.printf(
        "RESULT %s: %d files moved, %d opened, %d failed opens%n",
        System.getProperty("os.name"), n, opened.get(), sharingViolations.get());
  }
}
