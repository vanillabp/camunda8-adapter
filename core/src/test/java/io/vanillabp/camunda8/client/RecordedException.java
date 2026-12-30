package io.vanillabp.camunda8.client;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * An exception of a real application, read back from the stack trace Java printed for it. The
 * recordings are in <code>src/test/resources/stack-traces</code>. So a test sees the frames of
 * Spring, Quarkus and the Camunda client without having them on its classpath.
 * <p>
 * The recorded type is in {@link #toString()}, which is what a stack trace prints. The class
 * is always this one.
 */
final class RecordedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private static final String CAUSED_BY = "Caused by: ";

  private static final String SUPPRESSED = "Suppressed: ";

  /**
   * <code>at loader/module/type.method(source)</code>, where loader and module can be missing.
   */
  private static final Pattern FRAME = Pattern
      .compile("\\t*at (?:(.*)/)?([^/]+)\\.([^.(]+)\\(([^)]*)\\)");

  /**
   * What the stack trace printed for the exception: its type and its message.
   */
  private final String description;

  /**
   * The cause, set once it was read. Java prints it after the frames.
   */
  private Throwable recordedCause;

  private RecordedException(
      final String description) {

    super(description.contains(": ")
        ? description.substring(description.indexOf(": ") + 2)
        : null);
    this.description = description;

  }

  static RecordedException of(
      final String recording) {

    return new Reader(printed(recording).split("\n")).read("", "", null);

  }

  /**
   * The recording as Java printed it.
   */
  static String printed(
      final String recording) {

    try (var resource = RecordedException.class.getResourceAsStream("/stack-traces/"
        + recording)) {
      return new String(resource.readAllBytes(), StandardCharsets.UTF_8);
    } catch (final IOException e) {
      throw new UncheckedIOException(e);
    }

  }

  @Override
  public synchronized Throwable getCause() {

    return recordedCause;

  }

  @Override
  public String toString() {

    return description;

  }

  private static final class Reader {

    private final String[] lines;

    private int next;

    private Reader(
        final String[] lines) {

      this.lines = lines;

    }

    private boolean nextStartsWith(
        final String start) {

      return (next < lines.length) && lines[next].startsWith(start);

    }

    private RecordedException read(
        final String indent,
        final String caption,
        final RecordedException enclosing) {

      final var description = new StringBuilder(lines[next++].substring(indent.length() + caption.length()));
      // a message can have several lines
      while ((next < lines.length) && !nextStartsWith("\t") && !nextStartsWith(CAUSED_BY)) {
        description
            .append("\n")
            .append(lines[next++]);
      }
      final var exception = new RecordedException(description.toString());
      final var frames = new ArrayList<StackTraceElement>();
      while (nextStartsWith(indent
          + "\tat ")) {
        frames.add(frame(lines[next++]));
      }
      if (nextStartsWith(indent
          + "\t... ")) {
        final var shared = Integer.parseInt(lines[next++].replaceAll("\\D+", ""));
        final var around = List.of(enclosing.getStackTrace());
        frames.addAll(around.subList(around.size() - shared, around.size()));
      }
      exception.setStackTrace(frames.toArray(StackTraceElement[]::new));
      while (nextStartsWith(indent
          + "\t"
          + SUPPRESSED)) {
        exception.addSuppressed(read(indent
            + "\t", SUPPRESSED, exception));
      }
      if (nextStartsWith(indent + CAUSED_BY)) {
        exception.recordedCause = read(indent, CAUSED_BY, exception);
      }
      return exception;

    }

    private static StackTraceElement frame(
        final String line) {

      final var frame = FRAME.matcher(line);
      if (!frame.matches()) {
        throw new IllegalArgumentException("Not a frame: "
            + line);
      }
      final var origin = frame.group(1) == null
          ? List.of("")
          : Arrays.asList(frame.group(1).split("/", -1));
      final var source = frame.group(4).split(":");
      return new StackTraceElement(origin.size() > 1
          ? origin.get(0)
          : null, origin.getLast().isEmpty()
              ? null
              : origin.getLast(), null, frame.group(2), frame.group(3), source[0], source.length > 1
                  ? Integer.parseInt(source[1])
                  : -1);

    }

  }

}
