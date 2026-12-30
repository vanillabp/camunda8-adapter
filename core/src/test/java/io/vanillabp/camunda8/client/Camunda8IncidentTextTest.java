package io.vanillabp.camunda8.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.vanillabp.integration.test.utils.SuppressOutputExtension;

/**
 * What an incident with a stack trace shows, and what it leaves out. The recorded traces are
 * from real applications, see {@link RecordedException}.
 */
@ExtendWith(SuppressOutputExtension.class)
public class Camunda8IncidentTextTest {

  private static final int LIMIT = Camunda8Errors.INCIDENT_MESSAGE_LIMIT;

  private static final String CUT = "cut by VanillaBP";

  @ParameterizedTest
  @ValueSource(strings = {
      "spring-transaction.txt", "quarkus-interceptors.txt", "camunda-client.txt"
  })
  @DisplayName("A recorded trace is read back as Java printed it, so these tests see real traces")
  public void theRecordingsAreReadCompletely(
      final String recording) {

    assertEquals(RecordedException.printed(recording), printed(RecordedException.of(recording)));

  }

  @Test
  @DisplayName("A trace of a Spring transaction loses its proxies and interceptors")
  public void aSpringTraceLosesItsPlumbing() {

    // the limit of the engine, so nothing but the plumbing goes
    final var text = Camunda8IncidentText.of(RecordedException.of("spring-transaction.txt"), 10_000);

    assertFalse(text.contains(CUT), text);
    assertTrue(
        text.contains(
            """
                java.lang.IllegalStateException: order 15 was not placed
                	at com.example.orders.OrderService.placeOrder(OrderService.java:17)
                	... 11 frames left out (org.springframework.aop, org.springframework.transaction, jdk.internal.reflect and 2 more)
                	at com.example.orders.OrderWorkflowService.placeOrder(OrderWorkflowService.java:156)
                	... 23 frames left out (io.vanillabp.integration, io.camunda.client, io.vanillabp.camunda8 and 5 more)
                Caused by: org.springframework.dao.DataIntegrityViolationException: """),
        text);
    // a suppressed exception stays, with the frames of the application
    assertTrue(
        text.contains("""
            	Suppressed: java.lang.IllegalStateException: the order book is already closed
            		at com.example.orders.OrderBook.close(OrderBook.java:22)
            		... 5 frames left out (org.springframework.aop, jdk.internal.reflect, java.lang.reflect and 1 more)
            		at com.example.orders.OrderService$1.close(OrderService.java:13)
            		at com.example.orders.OrderService.placeOrder(OrderService.java:12)
            		... 35 more
            """),
        text);
    // and a library which is no plumbing stays as well
    assertTrue(text.contains("\tat org.h2.table.Column.validateConvertUpdateSequence(Column.java:406)\n"), text);
    assertFalse(text.contains("at org.springframework.aop"), text);
    assertFalse(text.contains("SpringCGLIB"), text);

  }

  @ParameterizedTest
  @ValueSource(strings = {
      "spring-transaction.txt", "quarkus-interceptors.txt", "camunda-client.txt"
  })
  @DisplayName("Within the limit of the cluster, every cause and every frame of the application is there")
  public void theCausesAndTheApplicationSurvive(
      final String recording) {

    final var exception = RecordedException.of(recording);

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    assertTrue(text.contains("frames left out ("), text);
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      final var firstLine = cause.toString().lines().findFirst().orElseThrow();
      assertTrue(text.contains(firstLine), firstLine);
    }
    RecordedException
        .printed(recording)
        .lines()
        .filter(line -> line.contains("at com.example.") || line.contains("//com.example."))
        .filter(line -> !line.contains("$$SpringCGLIB") && !line.contains("_Subclass") && !line
            .contains("_ClientProxy"))
        .forEach(line -> assertTrue(text.contains(line), line));

  }

  @Test
  @DisplayName("A trace which fits without its plumbing is not cut, although it was too long before")
  public void aTraceWhichFitsAfterwardsIsNotCut() {

    final var exception = new IllegalStateException("the order is locked");
    exception
        .setStackTrace(
            frames(
                List.of(frame("com.example.orders.OrderService", "placeOrder", 17)),
                IntStream
                    .range(0, 100)
                    .mapToObj(
                        line -> frame("org.springframework.aop.framework.ReflectiveMethodInvocation", "proceed", line))
                    .toList()));
    assertTrue(bytes(printed(exception)) > LIMIT);

    assertEquals(
        """
            java.lang.IllegalStateException: the order is locked

            java.lang.IllegalStateException: the order is locked
            	at com.example.orders.OrderService.placeOrder(OrderService.java:17)
            	... 100 frames left out (org.springframework.aop)""",
        Camunda8IncidentText.of(exception, LIMIT));

  }

  @Test
  @DisplayName("The top frame stays although it is plumbing, and so does a single frame between two others")
  public void theTopFrameAndASingleFrameStay() {

    final var exception = new IllegalStateException("no thread left");
    exception
        .setStackTrace(
            frames(
                List
                    .of(
                        frame("java.util.concurrent.ThreadPoolExecutor", "reject", 1),
                        frame("com.example.orders.OrderService", "placeOrder", 2),
                        frame("java.lang.reflect.Method", "invoke", 3),
                        frame("com.example.orders.OrderWorkflowService", "placeOrder", 4))));

    assertTrue(
        Camunda8IncidentText
            .of(exception, LIMIT)
            .endsWith("""

                java.lang.IllegalStateException: no thread left
                	at java.util.concurrent.ThreadPoolExecutor.reject(ThreadPoolExecutor.java:1)
                	at com.example.orders.OrderService.placeOrder(OrderService.java:2)
                	at java.lang.reflect.Method.invoke(Method.java:3)
                	at com.example.orders.OrderWorkflowService.placeOrder(OrderWorkflowService.java:4)"""));

  }

  @Test
  @DisplayName("A recursion is shown once, with the number of its repetitions")
  public void aRecursionIsShownOnce() {

    final var visit = List
        .of(
            frame("com.example.orders.Tree", "visit", 10),
            frame("com.example.orders.Tree", "visitChildren", 20),
            frame("java.util.ArrayList", "forEach", 30));
    final var exception = new StackOverflowError();
    exception
        .setStackTrace(
            frames(
                List.of(frame("com.example.orders.Tree", "name", 5)),
                IntStream.range(0, 341).mapToObj(level -> visit).flatMap(List::stream).toList(),
                List.of(frame("com.example.orders.OrderWorkflowService", "placeOrder", 4))));

    assertEquals(
        """
            java.lang.StackOverflowError

            java.lang.StackOverflowError
            	at com.example.orders.Tree.name(Tree.java:5)
            	at com.example.orders.Tree.visit(Tree.java:10)
            	at com.example.orders.Tree.visitChildren(Tree.java:20)
            	at java.util.ArrayList.forEach(ArrayList.java:30)
            	... the 3 frames above repeat 340 more times, 1020 frames left out
            	at com.example.orders.OrderWorkflowService.placeOrder(OrderWorkflowService.java:4)""",
        Camunda8IncidentText.of(exception, LIMIT));

  }

  @Test
  @DisplayName("Plumbing which repeats is counted with the plumbing around it")
  public void repeatedPlumbingIsPlumbing() {

    final var exception = new IllegalStateException("late");
    exception
        .setStackTrace(
            frames(
                List.of(frame("com.example.orders.OrderService", "placeOrder", 1)),
                List.of(frame("java.lang.reflect.Method", "invoke", 1)),
                IntStream
                    .range(0, 5)
                    .mapToObj(level -> frame("org.springframework.aop.framework.Proxy", "proceed", 7))
                    .toList()));

    assertTrue(
        Camunda8IncidentText
            .of(exception, LIMIT)
            .endsWith("\n\t... 6 frames left out (org.springframework.aop, java.lang.reflect)"));

  }

  @Test
  @DisplayName("A text which is still too long loses its libraries first and keeps the application")
  public void librariesGoBeforeTheApplication() {

    final var application = IntStream
        .range(0, 20)
        .mapToObj(line -> frame("com.example.orders.OrderService", "step"
            + line, line))
        .toList();
    final var exception = new IllegalStateException("the order is locked");
    exception
        .setStackTrace(
            frames(
                IntStream
                    .range(0, 200)
                    .mapToObj(line -> frame("org.hibernate.engine.internal.Cascade", "cascade", line))
                    .toList(),
                application));

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    assertTrue(text.contains("... 190 frames left out (org.hibernate)"), text);
    application.forEach(frame -> assertTrue(text.contains("\tat "
        + frame), text));
    assertTrue(text.endsWith("\n... cut by VanillaBP to the 4000 characters the cluster keeps"), text);

  }

  @Test
  @DisplayName("Of too many frames of the application, the ones next to the failure stay")
  public void theFramesNextToTheFailureStay() {

    final var exception = new IllegalStateException("the order is locked");
    exception
        .setStackTrace(
            IntStream
                .range(0, 200)
                .mapToObj(line -> frame("com.example.orders.OrderService", "step"
                    + line, line))
                .toArray(StackTraceElement[]::new));

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(text.contains("OrderService.step0(OrderService.java:0)"), text);
    assertTrue(text.contains("OrderService.step19(OrderService.java:19)"), text);
    assertTrue(text.contains("\n\t... 180 frames left out (com.example.orders)\n"), text);

  }

  @Test
  @DisplayName("A long message is shortened in the trace, and the text says by how much")
  public void aLongMessageIsShortened() {

    final var exception = new IllegalStateException("x".repeat(5000));
    exception
        .setStackTrace(frames(List.of(frame("com.example.orders.OrderService", "placeOrder", 17))));

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    assertEquals(3, text.split("x \\.\\.\\. \\(4763 more characters\\)").length, text);
    assertTrue(text.contains("OrderService.placeOrder(OrderService.java:17)"), text);

  }

  @Test
  @DisplayName("Of a long chain of causes, the innermost one keeps its message and its frames")
  public void theInnermostCauseKeepsItsFrames() {

    final var innermost = new IOException("the cause somebody looks for");
    innermost.setStackTrace(frames(List.of(frame("com.example.orders.OrderBook", "write", 99))));
    var exception = innermost;
    for (var level = 0; level < 40; level++) {
      exception = new IOException("wrapper "
          + level
          + " "
          + "x".repeat(200), exception);
      exception
          .setStackTrace(
              frames(
                  List
                      .of(
                          frame("com.example.orders.Layer"
                              + level, "call", level),
                          frame("com.example.orders.OrderWorkflowService", "placeOrder", 4))));
    }

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    final var trace = text.substring(text.indexOf("\n\n"));
    assertTrue(trace.contains("com.example.orders.Layer39.call"), text);
    assertTrue(trace.contains(" exceptions left out\n"), text);
    assertTrue(trace.contains("Caused by: java.io.IOException: the cause somebody looks for\n"), text);
    assertTrue(trace.contains("com.example.orders.OrderBook.write(OrderBook.java:99)"), text);
    assertTrue(text.endsWith("characters the cluster keeps"), text);

  }

  @Test
  @DisplayName("Suppressed exceptions go before a cause goes, and the text counts them")
  public void suppressedExceptionsGoBeforeACause() {

    final var cause = new IOException("disk full");
    cause.setStackTrace(frames(List.of(frame("com.example.orders.OrderBook", "write", 99))));
    final var exception = new IllegalStateException("the order is locked", cause);
    exception.setStackTrace(frames(List.of(frame("com.example.orders.OrderService", "placeOrder", 1))));
    for (var index = 0; index < 100; index++) {
      final var suppressed = new IOException("not closed: "
          + index);
      suppressed.setStackTrace(frames(List.of(frame("com.example.orders.OrderBook", "close", index))));
      exception.addSuppressed(suppressed);
    }

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    assertTrue(text.contains("Suppressed: java.io.IOException: not closed: 0\n"), text);
    assertTrue(text.contains(" exceptions left out\nCaused by: java.io.IOException: disk full\n"), text);
    assertTrue(text.contains("com.example.orders.OrderBook.write(OrderBook.java:99)"), text);

  }

  @ParameterizedTest
  @ValueSource(strings = {
      "in the outermost wrapper", "in several wrappers", "inside a suppressed exception", "as the cause of a suppressed exception"
  })
  @DisplayName("The innermost cause keeps its frames although it is suppressed further up as well")
  public void theInnermostCauseKeepsItsFramesWhenItIsSuppressedToo(
      final String suppressed) {

    final var innermost = new IOException("the cause somebody looks for");
    innermost
        .setStackTrace(
            IntStream
                .range(0, 60)
                .mapToObj(line -> frame("com.example.orders.OrderBook", "write"
                    + line, line))
                .toArray(StackTraceElement[]::new));
    var exception = innermost;
    for (var level = 0; level < 30; level++) {
      exception = new IOException("wrapper "
          + level
          + " "
          + "x".repeat(200), exception);
      exception.setStackTrace(frames(List.of(frame("com.example.orders.Layer"
          + level, "call", level))));
      final var outermost = level == 29;
      switch (suppressed) {
        case "in the outermost wrapper" -> {
          if (outermost) {
            exception.addSuppressed(innermost);
          }
        }
        case "in several wrappers" -> {
          if ((level % 10) == 9) {
            exception.addSuppressed(innermost);
          }
        }
        default -> {
          if (outermost) {
            final var notClosed = suppressed.startsWith("inside")
                ? new IOException("not closed")
                : new IOException("not closed", innermost);
            notClosed.setStackTrace(frames(List.of(frame("com.example.orders.OrderBook", "close", 7))));
            if (notClosed.getCause() == null) {
              notClosed.addSuppressed(innermost);
            }
            exception.addSuppressed(notClosed);
          }
        }
      }
    }

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    final var trace = text.substring(text.indexOf("\n\n"));
    assertTrue(trace.contains("com.example.orders.Layer29.call"), text);
    assertTrue(trace.contains("java.io.IOException: the cause somebody looks for\n"), text);
    assertTrue(trace.contains("com.example.orders.OrderBook.write0(OrderBook.java:0)"), text);
    // the causes next to it come before what was only suppressed
    assertTrue(trace.contains("com.example.orders.Layer0.call"), text);

  }

  @Test
  @DisplayName("Characters of several bytes push neither the innermost cause nor its frames out")
  public void theRoomIsCountedInBytes() {

    final var innermost = new IOException("中".repeat(1000));
    innermost.setStackTrace(frames(List.of(frame("com.example.orders.OrderBook", "write", 99))));
    // the pair is cut by the limit of a line, one char later in each of the two exceptions
    final var wrapper = new IllegalStateException("x"
        + "😀".repeat(1000), innermost);
    wrapper.setStackTrace(frames(List.of(frame("com.example.orders.OrderService", "placeOrder", 1))));
    final var exception = new IllegalStateException("😀".repeat(1000), wrapper);
    exception.setStackTrace(frames(List.of(frame("com.example.orders.OrderWorkflowService", "placeOrder", 4))));

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    assertEquals(text, new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "no half character");
    assertTrue(text.substring(0, text.indexOf("\n\n")).contains("Caused by: java.io.IOException: 中"), text);
    assertTrue(text.contains("com.example.orders.OrderBook.write(OrderBook.java:99)"), text);

  }

  @Test
  @DisplayName("Where even one exception is too long, the end of the text is cut and the last line counts it")
  public void theEndIsCutAtLast() {

    final var exception = new IllegalStateException("late");
    exception
        .setStackTrace(frames(List.of(frame("com.example."
            + "x".repeat(5000), "call", 1))));

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    assertTrue(text.startsWith("java.lang.IllegalStateException: late\n\n"), text);
    assertTrue(
        text.matches(
            "(?s).*\n\\.\\.\\. \\d+ more characters, cut by VanillaBP to the 4000 characters the cluster keeps"),
        text);

  }

  @Test
  @DisplayName("Two exceptions which name each other do not make the text endless")
  @Timeout(5)
  public void aRingEndsAsJavaEndsIt() {

    final var first = new IllegalStateException("first");
    final var second = new IllegalStateException("second", first);
    first.initCause(second);
    first.setStackTrace(frames(List.of(frame("com.example.orders.OrderService", "placeOrder", 1))));
    second.setStackTrace(frames(List.of(frame("com.example.orders.OrderBook", "write", 2))));

    assertTrue(
        Camunda8IncidentText
            .of(first, LIMIT)
            .endsWith("\nCaused by: [CIRCULAR REFERENCE: java.lang.IllegalStateException: first]"));

  }

  @Test
  @DisplayName("An exception without a stack trace is its message")
  public void anExceptionWithoutFrames() {

    final var exception = new IllegalStateException("fast");
    exception.setStackTrace(new StackTraceElement[0]);

    assertEquals(
        "java.lang.IllegalStateException: fast\n\njava.lang.IllegalStateException: fast",
        Camunda8IncidentText.of(exception, LIMIT));

  }

  @Test
  @DisplayName("A chain of thousands of causes is done in a moment")
  @Timeout(10)
  public void aVeryLongChainIsNoProblem() {

    var exception = new RuntimeException("innermost");
    for (var level = 0; level < 5000; level++) {
      exception = new RuntimeException("level "
          + level, exception);
    }

    final var text = Camunda8IncidentText.of(exception, LIMIT);

    assertTrue(bytes(text) <= LIMIT, text);
    assertTrue(text.contains("\nCaused by: java.lang.RuntimeException: innermost\n\n"), text);

  }

  private static StackTraceElement frame(
      final String className,
      final String method,
      final int line) {

    final var name = className.substring(className.lastIndexOf('.') + 1);
    return new StackTraceElement(className, method, name
        + ".java", line);

  }

  @SafeVarargs
  private static StackTraceElement[] frames(
      final List<StackTraceElement>... parts) {

    final var frames = new ArrayList<StackTraceElement>();
    for (final var part : parts) {
      frames.addAll(part);
    }
    return frames.toArray(StackTraceElement[]::new);

  }

  private static String printed(
      final Throwable throwable) {

    final var printed = new StringWriter();
    throwable.printStackTrace(new PrintWriter(printed));
    return printed.toString();

  }

  private static int bytes(
      final String text) {

    return text.getBytes(StandardCharsets.UTF_8).length;

  }

}
