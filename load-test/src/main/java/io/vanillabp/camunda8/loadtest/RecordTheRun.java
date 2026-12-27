package io.vanillabp.camunda8.loadtest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.vanillabp.loadharness.record.CompareRuns;
import io.vanillabp.loadharness.record.LoadRecord;

/**
 * Writes the row of a run: what {@link CompareRuns} of the harness writes, plus the columns
 * which say which BPMS answered.
 * <p>
 * A new cluster version moves the numbers as much as a change of ours does. In the graph
 * both are a step, and only the row can tell them apart. So every row names the release line,
 * the cluster image and the client of each side. The harness has no option for columns of
 * its own, and its record takes a new column at the end of its header. So the harness judges
 * the run and writes its row into a copy of the record first. This class then takes that
 * row, adds the columns and appends it to the record itself.
 * <p>
 * It takes the options of {@link CompareRuns} and these:
 *
 * <pre>
 * --bpms-line 8.10 --bpms-image camunda/camunda:8.10.13
 * --bpms-client-baseline 8.10.13 --bpms-client-candidate 8.10.13
 * </pre>
 *
 * The exit code is the one of {@link CompareRuns}.
 */
final class RecordTheRun {

  /**
   * The first argument of the application which runs this class instead of a round.
   */
  static final String COMMAND = "record";

  /**
   * The options of this class, and the columns they fill, in this order.
   */
  private static final Map<String, String> BPMS_COLUMNS = bpmsColumns();

  private RecordTheRun() {
  }

  private static Map<String, String> bpmsColumns() {

    final var columns = new LinkedHashMap<String, String>();
    columns.put("bpms-line", "bpms.line");
    columns.put("bpms-image", "bpms.image");
    columns.put("bpms-client-baseline", "bpms.client.baseline");
    columns.put("bpms-client-candidate", "bpms.client.candidate");
    return columns;

  }

  /**
   * Writes the row.
   *
   * @param args The options, see the class comment
   * @return The exit code of {@link CompareRuns}
   */
  static int run(
      final String[] args) {

    final var harnessArgs = new ArrayList<String>();
    final var bpms = new LinkedHashMap<String, String>();
    Path record = null;
    for (var index = 0; index < args.length; index++) {
      final var name = args[index].startsWith("--")
          ? args[index].substring(2)
          : "";
      if (index + 1 >= args.length) {
        System.err.printf("Expected '--name value' pairs, but '%s' has no value%n", args[index]);
        return CompareRuns.NOTHING_WRITTEN;
      }
      final var value = args[++index];
      if (BPMS_COLUMNS.containsKey(name)) {
        bpms.put(BPMS_COLUMNS.get(name), value.replace(',', ' ').trim());
      } else if ("record".equals(name)) {
        record = Path.of(value);
      } else {
        harnessArgs.add("--" + name);
        harnessArgs.add(value);
      }
    }
    final var missing = BPMS_COLUMNS
        .entrySet()
        .stream()
        .filter(column -> !bpms.containsKey(column.getValue()))
        .map(column -> "--" + column.getKey())
        .toList();
    if ((record == null) || !missing.isEmpty()) {
      System.err.printf("Missing option(s): %s%n", String.join(", ", record == null
          ? concat("--record", missing)
          : missing));
      return CompareRuns.NOTHING_WRITTEN;
    }

    try {
      final var parent = record.toAbsolutePath().getParent();
      Files.createDirectories(parent);
      final var judged = Files.createTempFile(parent, record.getFileName().toString(), ".judged");
      try {
        if (Files.exists(record)) {
          Files.copy(record, judged, StandardCopyOption.REPLACE_EXISTING);
        }
        harnessArgs.add("--record");
        harnessArgs.add(judged.toString());
        final var exitCode = CompareRuns.run(harnessArgs.toArray(String[]::new));
        if (exitCode == CompareRuns.NOTHING_WRITTEN) {
          return exitCode;
        }
        final var row = new LinkedHashMap<>(LoadRecord.read(judged).rows().getLast());
        row.putAll(bpms);
        final var history = LoadRecord.read(record);
        history.append(row);
        history.write(record);
        return exitCode;
      } finally {
        Files.deleteIfExists(judged);
      }
    } catch (IOException | RuntimeException e) {
      System.err.println("Nothing was written to the record: "
          + e.getMessage());
      return CompareRuns.NOTHING_WRITTEN;
    }

  }

  private static List<String> concat(
      final String first,
      final List<String> rest) {

    final var all = new ArrayList<String>();
    all.add(first);
    all.addAll(rest);
    return all;

  }

}
