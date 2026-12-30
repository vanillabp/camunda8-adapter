package io.vanillabp.camunda8.client;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The text of an incident which carries a stack trace: the chain of causes, and below it the
 * stack trace without what says nothing about the failure. Decision 81 in the repository's
 * DECISIONS.md says why the text looks like this, and where its limit comes from.
 * <p>
 * A stack trace of a Spring or Quarkus application is mostly plumbing: reflection, proxies,
 * interceptors, and the way from the thread pool to the method which serves the task. It is
 * the same for every job, and it takes the room which the causes need. So it is taken out
 * first, whether the text is too long or not. One line stands in its place and says how many
 * frames were left out, and from which packages. Only a text which is still too long after
 * that loses more, step by step, see {@link #STEPS}. What always stays is the top frame and
 * the first frame of the application, of every exception which is shown.
 * <p>
 * This class uses nothing but the JDK, and nothing newer than Java 17. So the adapter of
 * version 1 can carry a copy of it.
 */
final class Camunda8IncidentText {

  /**
   * Frames which are plumbing, wherever they stand in a trace. The start of the class name
   * decides. Each entry is also the name which the line in their place gives.
   */
  private static final List<String> PLUMBING = List
      .of(
          // reflection
          "java.lang.reflect", "java.lang.invoke", "jdk.internal.reflect", "net.bytebuddy",
          // interceptors
          "org.springframework.aop", "org.springframework.cglib", "org.springframework.transaction",
          "org.springframework.dao.support", "org.springframework.data.repository.core.support",
          "org.springframework.util.ReflectionUtils", "org.aspectj", "io.quarkus.arc", "io.quarkus.narayana",
          // from the thread pool to the method which serves the task
          "java.util.concurrent", "java.lang.Thread", "java.lang.VirtualThread", "org.jboss.threads",
          "io.camunda.client", "io.camunda.zeebe.client", "io.vanillabp.camunda8", "io.vanillabp.integration");

  /**
   * Classes which a framework generates around a class of the application. They live in the
   * package of the application, but nobody wrote them: the proxies of Spring, Hibernate and
   * the JDK, and the subclasses and client proxies of Quarkus.
   */
  private static final Pattern GENERATED_CLASS = Pattern
      .compile("\\$\\$(SpringCGLIB|EnhancerBy|FastClass)|\\$Proxy\\d|\\$ByteBuddy\\$|\\$HibernateProxy\\$"
          + "|_Subclass(\\$|$)|_ClientProxy$|_Bean$");

  /**
   * What the line in place of a generated class says instead of a package.
   */
  private static final String GENERATED = "generated proxies";

  /**
   * Code which certainly is not the application's. Their frames may say something about the
   * failure, so they only go once the text is too long. A library which is missing here
   * counts as the application. That is the safe side: its frames stay.
   */
  private static final List<String> LIBRARIES = List
      .of(
          "java", "javax", "jakarta", "jdk", "sun", "com.sun", "kotlin", "kotlinx", "scala", "groovy",
          "org.springframework", "org.hibernate", "org.eclipse.persistence", "org.apache", "org.jboss", "org.aspectj",
          "io.quarkus", "io.smallrye", "io.vertx", "io.netty", "io.grpc", "io.agroal", "io.micrometer",
          "io.opentelemetry", "com.arjuna", "com.zaxxer", "com.fasterxml", "tools.jackson", "com.google", "com.mongodb",
          "org.postgresql", "org.h2", "org.mariadb", "com.mysql", "oracle", "com.microsoft.sqlserver", "com.ibm.db2",
          "reactor", "org.reactivestreams", "okhttp3", "org.slf4j", "ch.qos.logback", "org.junit", "org.mockito");

  /**
   * How much of an exception the text shows.
   *
   * @param libraryFrames How many frames of {@link #LIBRARIES} one exception shows at most
   * @param applicationFrames How many frames of the application one exception shows at most
   * @param messageLimit How long a message in the stack trace may be. The chain of causes
   *          above the trace has a limit of its own
   */
  private record Detail(
                        int libraryFrames,
                        int applicationFrames,
                        int messageLimit) {
  }

  private static final int ALL = Integer.MAX_VALUE;

  /**
   * The longest line of the chain of causes. A message can be very long, for example one
   * which repeats the messages of all its causes. One such line must not push the innermost
   * cause out of the incident.
   */
  private static final int CAUSE_LINE_LIMIT = 300;

  /**
   * What the text shows without a cut.
   */
  private static final Detail WITHOUT_PLUMBING = new Detail(ALL, ALL, ALL);

  /**
   * The steps in which a text gets shorter which is still too long without the plumbing. The
   * first one which fits is taken. The frames of the libraries go first, then long messages,
   * because the chain of causes has their beginning. The application's own frames go last,
   * and the ones next to the failure stay.
   */
  private static final List<Detail> STEPS = List
      .of(
          new Detail(10, ALL, ALL),
          new Detail(5, ALL, ALL),
          new Detail(0, ALL, ALL),
          new Detail(0, ALL, CAUSE_LINE_LIMIT),
          new Detail(0, 20, CAUSE_LINE_LIMIT),
          new Detail(0, 10, CAUSE_LINE_LIMIT),
          new Detail(0, 5, CAUSE_LINE_LIMIT),
          new Detail(0, 3, CAUSE_LINE_LIMIT),
          new Detail(0, 1, CAUSE_LINE_LIMIT / 2));

  /**
   * The longest sequence of frames which is recognised when it repeats. A method which calls
   * itself through a proxy puts a few dozen frames between two of its own.
   */
  private static final int LONGEST_REPETITION = 100;

  /**
   * How many packages the line in place of left out frames names.
   */
  private static final int PACKAGES_NAMED = 3;

  /**
   * What starts every line of the chain of causes after the first one. It is the words Java
   * itself uses in a stack trace.
   */
  private static final String CAUSED_BY = "Caused by: ";

  /**
   * The room kept for the line which says how many causes were left out.
   */
  private static final int LEFT_OUT_LINE = 50;

  /**
   * One exception of the trace, at the place where Java prints it.
   *
   * @param throwable The exception
   * @param enclosing The exception this one is a cause of or suppressed in, or
   *          <code>null</code>
   * @param caption What Java writes in front of it
   * @param indent The tabs in front of its lines. A suppressed exception is indented
   * @param circular Whether the trace already has it further up
   */
  private record Traced(
                        Throwable throwable,
                        Traced enclosing,
                        String caption,
                        String indent,
                        boolean circular) {
  }

  /**
   * A frame, or a sequence of frames which repeats.
   *
   * @param frames One frame, or the sequence
   * @param repeated How often the sequence repeats after it was there once
   */
  private record Calls(
                       List<StackTraceElement> frames,
                       int repeated) {
  }

  private Camunda8IncidentText() {
    // static helper
  }

  /**
   * The text of an incident: the chain of causes, one line per cause and the innermost one
   * last, and the stack trace without its plumbing.
   *
   * @param throwable What the handler threw
   * @param limit How many bytes in UTF-8 the text may take at most
   * @return The text, never longer than the limit
   */
  static String of(
      final Throwable throwable,
      final int limit) {

    final var causes = chainOfCauses(throwable, limit / 2)
        + "\n\n";
    final var traced = inTheOrderJavaPrintsThem(throwable);
    final var everything = noneShown();
    everything.addAll(traced);
    final var whole = causes + stackTrace(traced, everything, WITHOUT_PLUMBING);
    if (bytes(whole) <= limit) {
      return whole;
    }
    final var cutNote = "\n"
        + cutNote(limit);
    final var room = limit - bytes(cutNote);
    for (final var step : STEPS) {
      final var text = causes + stackTrace(traced, everything, step);
      if (bytes(text) <= room) {
        return text + cutNote;
      }
    }
    return cutToTheLimit(
        causes + stackTraceOfTheMostImportant(traced, STEPS.get(STEPS.size() - 1), room - bytes(causes)) + cutNote,
        limit);

  }

  /**
   * The type of the exception and its message, or only the type where there is no message.
   */
  static String typeAndMessage(
      final Throwable throwable) {

    final var message = throwable.getMessage();
    return (message == null) || message.isBlank()
        ? throwable.getClass().getName()
        : "%s: %s".formatted(throwable.getClass().getName(), message);

  }

  private static String cutNote(
      final int limit) {

    return "... cut by VanillaBP to the %d characters the cluster keeps".formatted(Integer.valueOf(limit));

  }

  /**
   * The chain of causes, one line per level, the innermost cause last. Where the chain is
   * longer than its room, the outermost cause stays, and so do as many of the innermost ones
   * as fit. One line in between says how many causes were left out.
   */
  private static String chainOfCauses(
      final Throwable throwable,
      final int room) {

    final var causes = new ArrayList<String>();
    // a chain of causes can be a ring
    final var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
    var current = throwable;
    while ((current != null) && seen.add(current)) {
      causes.add(inOneLine(typeAndMessage(current), CAUSE_LINE_LIMIT));
      current = current.getCause();
    }
    final var innermostKept = new ArrayDeque<String>();
    var used = bytes(causes.get(0)) + LEFT_OUT_LINE;
    var index = causes.size() - 1;
    while (index > 0) {
      final var line = "\n"
          + CAUSED_BY
          + causes.get(index);
      used += bytes(line);
      if (used > room) {
        break;
      }
      innermostKept.addFirst(line);
      index--;
    }
    final var text = new StringBuilder(causes.get(0));
    if (index > 0) {
      text
          .append("\n")
          .append(CAUSED_BY)
          .append("... ")
          .append(counted(index, "cause"))
          .append(" left out");
    }
    innermostKept.forEach(text::append);
    return text.toString();

  }

  /**
   * The text in one line, cut where it is longer than the limit. The end says how much is
   * missing.
   */
  private static String inOneLine(
      final String text,
      final int limit) {

    final var line = text.replaceAll("\\s+", " ");
    if (line.length() <= limit) {
      return line;
    }
    // room for the note, and never between the two halves of one character
    var end = limit - 30;
    if (Character.isHighSurrogate(line.charAt(end - 1))) {
      end--;
    }
    return "%s ... (%d more characters)"
        .formatted(line.substring(0, end), Integer.valueOf(line.length() - end));

  }

  /**
   * The exception, everything suppressed in it and everything it was caused by, in the order
   * of a stack trace Java prints.
   */
  private static List<Traced> inTheOrderJavaPrintsThem(
      final Throwable throwable) {

    final var traced = new ArrayList<Traced>();
    collect(
        new Traced(throwable, null, "", "", false),
        Collections.newSetFromMap(new IdentityHashMap<>()),
        traced);
    return traced;

  }

  private static void collect(
      final Traced start,
      final Set<Throwable> seen,
      final List<Traced> traced) {

    // the causes are a loop and not a recursion, because a chain of them can be long
    var current = start;
    while (current != null) {
      if (!seen.add(current.throwable())) {
        traced
            .add(
                new Traced(current.throwable(), current.enclosing(), current.caption(), current.indent(), true));
        return;
      }
      traced.add(current);
      for (final var suppressed : current.throwable().getSuppressed()) {
        collect(
            new Traced(suppressed, current, "Suppressed: ", current.indent()
                + "\t", false),
            seen,
            traced);
      }
      final var cause = current.throwable().getCause();
      current = cause == null
          ? null
          : new Traced(cause, current, CAUSED_BY, current.indent(), false);
    }

  }

  /**
   * The stack trace of as many exceptions as fit into the room. The outermost one comes
   * first, then the causes from the innermost one outwards, then what was suppressed. A cut
   * at the end would take exactly the innermost cause away.
   */
  private static String stackTraceOfTheMostImportant(
      final List<Traced> traced,
      final Detail detail,
      final int room) {

    // an exception can be a cause and suppressed as well. Its frames are where the trace names
    // it first, and that can be the place where it is suppressed
    final var withFrames = new IdentityHashMap<Throwable, Traced>();
    traced
        .stream()
        .filter(exception -> !exception.circular())
        .forEach(exception -> withFrames.put(exception.throwable(), exception));
    final var byImportance = new ArrayList<Traced>();
    var cause = traced.get(0).throwable();
    while (withFrames.containsKey(cause)) {
      byImportance.add(withFrames.remove(cause));
      cause = cause.getCause();
    }
    // the outermost one stays in front
    Collections.reverse(byImportance.subList(1, byImportance.size()));
    traced
        .stream()
        .filter(exception -> exception.circular() || withFrames.containsKey(exception.throwable()))
        .forEach(byImportance::add);

    final var shown = noneShown();
    var text = "";
    for (final var exception : byImportance) {
      shown.add(exception);
      final var longer = stackTrace(traced, shown, detail);
      if (!text.isEmpty() && (bytes(longer) > room)) {
        break;
      }
      text = longer;
    }
    return text;

  }

  /**
   * An empty set which compares by identity. A record compares its content, and that would
   * walk the whole chain of causes for every question.
   */
  private static Set<Traced> noneShown() {

    return Collections.newSetFromMap(new IdentityHashMap<>());

  }

  /**
   * The stack trace, in the form Java gives it.
   *
   * @param traced Every exception, in the order Java prints them
   * @param shown The ones which are shown. A line counts the others
   * @param detail How much of each exception is shown
   */
  private static String stackTrace(
      final List<Traced> traced,
      final Set<Traced> shown,
      final Detail detail) {

    final var lines = new ArrayList<String>();
    var leftOut = 0;
    for (final var exception : traced) {
      if (!shown.contains(exception)) {
        leftOut++;
        continue;
      }
      if (leftOut > 0) {
        lines
            .add("... %s left out".formatted(counted(leftOut, "exception")));
        leftOut = 0;
      }
      addLinesOf(exception, shown, detail, lines);
    }
    if (leftOut > 0) {
      lines.add("... %s left out".formatted(counted(leftOut, "exception")));
    }
    return String.join("\n", lines);

  }

  private static void addLinesOf(
      final Traced exception,
      final Set<Traced> shown,
      final Detail detail,
      final List<String> lines) {

    final var description = String.valueOf(exception.throwable());
    final var message = detail.messageLimit() == ALL
        ? description
        : inOneLine(description, detail.messageLimit());
    if (exception.circular()) {
      lines
          .add("%s%s[CIRCULAR REFERENCE: %s]".formatted(exception.indent(), exception.caption(), message));
      return;
    }
    lines
        .add(exception.indent() + exception.caption() + message);

    final var frames = Arrays.asList(exception.throwable().getStackTrace());
    var own = frames.size() - framesInCommon(frames, nearestShownAround(exception, shown));
    if (detail.applicationFrames() != ALL) {
      // the exception around this one may no longer show the frame both have in common
      own = Math.max(own, firstOfTheApplication(frames) + 1);
    }
    addFrames(frames.subList(0, own), exception.indent(), detail, lines);
    if (own < frames.size()) {
      // in the words of Java: the last frames are the ones of the exception around this one
      lines.add("%s\t... %d more".formatted(exception.indent(), Integer.valueOf(frames.size() - own)));
    }

  }

  private static Traced nearestShownAround(
      final Traced exception,
      final Set<Traced> shown) {

    var around = exception.enclosing();
    while ((around != null) && !shown.contains(around)) {
      around = around.enclosing();
    }
    return around;

  }

  private static int framesInCommon(
      final List<StackTraceElement> frames,
      final Traced around) {

    if (around == null) {
      return 0;
    }
    final var others = around.throwable().getStackTrace();
    var common = 0;
    while ((common < frames.size()) && (common < others.length) && frames
        .get(frames.size() - 1 - common)
        .equals(others[others.length - 1 - common])) {
      common++;
    }
    return common;

  }

  private static int firstOfTheApplication(
      final List<StackTraceElement> frames) {

    for (var index = 0; index < frames.size(); index++) {
      if (isApplication(frames.get(index))) {
        return index;
      }
    }
    return -1;

  }

  private static void addFrames(
      final List<StackTraceElement> frames,
      final String indent,
      final Detail detail,
      final List<String> lines) {

    final var leftOut = new ArrayList<StackTraceElement>();
    var applicationFrames = 0;
    var libraryFrames = 0;
    var topFrame = true;
    for (final var calls : withoutRepetitions(frames)) {
      var anyShown = false;
      for (final var frame : calls.frames()) {
        final var application = isApplication(frame);
        final var show = topFrame || (application
            ? applicationFrames < detail.applicationFrames()
            : (libraryFrames < detail.libraryFrames()) && (plumbing(frame) == null));
        topFrame = false;
        if (!show) {
          leftOut.add(frame);
          continue;
        }
        if (application) {
          applicationFrames++;
        } else {
          libraryFrames++;
        }
        anyShown = true;
        addLeftOut(leftOut, indent, lines);
        lines.add(line(indent, frame));
      }
      if (calls.repeated() == 0) {
        continue;
      }
      if (anyShown) {
        addLeftOut(leftOut, indent, lines);
        lines
            .add("%s\t... the %s above repeat %s, %d frames left out"
                .formatted(
                    indent,
                    counted(calls.frames().size(), "frame"),
                    counted(calls.repeated(), "more time"),
                    Integer.valueOf(calls.frames().size() * calls.repeated())));
      } else {
        for (var time = 0; time < calls.repeated(); time++) {
          leftOut.addAll(calls.frames());
        }
      }
    }
    addLeftOut(leftOut, indent, lines);

  }

  private static String line(
      final String indent,
      final StackTraceElement frame) {

    return indent
        + "\tat "
        + frame;

  }

  /**
   * Writes the line which stands for the frames left out so far. A single frame is written as
   * it is, because that line would not be shorter.
   */
  private static void addLeftOut(
      final List<StackTraceElement> leftOut,
      final String indent,
      final List<String> lines) {

    if (leftOut.size() == 1) {
      lines.add(line(indent, leftOut.get(0)));
    } else if (!leftOut.isEmpty()) {
      final var packages = new LinkedHashMap<String, Integer>();
      leftOut.forEach(frame -> packages.merge(whereItIsFrom(frame), 1, Integer::sum));
      // the ones most frames are from
      final var named = packages
          .entrySet()
          .stream()
          .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
          .limit(PACKAGES_NAMED)
          .map(Map.Entry::getKey)
          .toList();
      lines
          .add("%s\t... %d frames left out (%s%s)"
              .formatted(
                  indent,
                  Integer.valueOf(leftOut.size()),
                  String.join(", ", named),
                  packages.size() > named.size()
                      ? " and %d more".formatted(Integer.valueOf(packages.size() - named.size()))
                      : ""));
    }
    leftOut.clear();

  }

  /**
   * Keeps a sequence of frames which repeats, as a recursion leaves it, only once.
   */
  private static List<Calls> withoutRepetitions(
      final List<StackTraceElement> frames) {

    final var calls = new ArrayList<Calls>();
    var index = 0;
    while (index < frames.size()) {
      var length = 1;
      var repeated = 0;
      for (var candidate = 1; candidate <= Math.min(LONGEST_REPETITION, (frames.size() - index) / 2); candidate++) {
        final var times = repetitions(frames, index, candidate);
        // one line would take the place of one line
        if ((times * candidate) > 1) {
          length = candidate;
          repeated = times;
          break;
        }
      }
      calls.add(new Calls(frames.subList(index, index + length), repeated));
      index += length * (repeated + 1);
    }
    return calls;

  }

  private static int repetitions(
      final List<StackTraceElement> frames,
      final int start,
      final int length) {

    var matching = 0;
    while (((start + length + matching) < frames.size()) && frames
        .get(start + matching)
        .equals(frames.get(start + length + matching))) {
      matching++;
    }
    return matching / length;

  }

  private static boolean isApplication(
      final StackTraceElement frame) {

    return (plumbing(frame) == null) && (startOf(LIBRARIES, frame.getClassName()) == null);

  }

  /**
   * What kind of plumbing the frame is, or <code>null</code> where it is none.
   */
  private static String plumbing(
      final StackTraceElement frame) {

    return GENERATED_CLASS.matcher(frame.getClassName()).find()
        ? GENERATED
        : startOf(PLUMBING, frame.getClassName());

  }

  private static String whereItIsFrom(
      final StackTraceElement frame) {

    final var plumbing = plumbing(frame);
    if (plumbing != null) {
      return plumbing;
    }
    final var library = startOf(LIBRARIES, frame.getClassName());
    if (library != null) {
      return library;
    }
    final var endOfPackage = frame.getClassName().lastIndexOf('.');
    return endOfPackage < 0
        ? frame.getClassName()
        : frame.getClassName().substring(0, endOfPackage);

  }

  /**
   * The entry the class name is or starts with, up to a full stop or a nested class.
   */
  private static String startOf(
      final List<String> entries,
      final String className) {

    for (final var entry : entries) {
      if (className.startsWith(entry) && ((className.length() == entry.length()) || (className
          .charAt(entry.length()) == '.') || (className.charAt(entry.length()) == '$'))) {
        return entry;
      }
    }
    return null;

  }

  private static String counted(
      final int number,
      final String what) {

    return "%d %s%s"
        .formatted(
            Integer.valueOf(number),
            what,
            number == 1
                ? ""
                : "s");

  }

  /**
   * The text, cut at its end so that it takes at most the given number of bytes in UTF-8, with
   * a last line which says how much was cut. A character never takes less than one byte, so
   * the text then also has at most that many characters.
   */
  static String cutToTheLimit(
      final String text,
      final int limit) {

    if (bytes(text) <= limit) {
      return text;
    }
    // walked by code point, so a character which needs two chars is never cut in half. Half
    // of it would turn into a question mark
    final var longestNote = "\n... %d more characters, %s"
        .formatted(Integer.valueOf(text.length()), cutNote(limit).substring(4));
    final var room = limit - bytes(longestNote);
    var end = 0;
    var used = 0;
    while (end < text.length()) {
      final var codePoint = text.codePointAt(end);
      used += bytes(codePoint);
      if (used > room) {
        break;
      }
      end += Character.charCount(codePoint);
    }
    return "%s\n... %d more characters, %s"
        .formatted(
            text.substring(0, end),
            Integer.valueOf(text.length() - end),
            cutNote(limit).substring(4));

  }

  private static int bytes(
      final String text) {

    return text.getBytes(StandardCharsets.UTF_8).length;

  }

  private static int bytes(
      final int codePoint) {

    if (codePoint < 0x80) {
      return 1;
    }
    if (codePoint < 0x800) {
      return 2;
    }
    return codePoint < 0x10000
        ? 3
        : 4;

  }

}
