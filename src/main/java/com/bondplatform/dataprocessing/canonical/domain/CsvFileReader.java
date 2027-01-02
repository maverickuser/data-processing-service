package com.bondplatform.dataprocessing.canonical.domain;

import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import com.bondplatform.dataprocessing.contract.domain.SourceContract.FooterRule;
import com.bondplatform.dataprocessing.shared.domain.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads a bhavcopy's structure and hands each data record's selected cells to the caller, one at a
 * time (LLD section 5.1).
 *
 * <p>The file is UTF-8 RFC 4180: comma-separated, double-quoted, a doubled quote as escape, CRLF or
 * LF record ends. A leading byte-order mark is ignored, and blank lines, including lines of only
 * whitespace, are skipped. The whole file is rejected if it is not valid UTF-8, has broken quoting,
 * has a record with another number of cells than the header, lacks a selected header, repeats a
 * header, or has no data record.
 *
 * <p>A contract that names the {@code bseNote} footer rule (LLD sections 5.1 and 26.3) has every
 * record of exactly one cell whose trimmed text starts with {@code NOTE:-} held back: if the file
 * ends after such records they are footer records, skipped and counted apart, never rows and never
 * errors; if a data record follows one, the file is rejected as {@code MALFORMED_CSV} by that
 * record's cell count. A contract without a footer rule reads exactly as before.
 *
 * <p>One broken shape is repaired (decision 0048): a record that a stray line break split in the
 * blank padding of a cell. A short record is joined with the next one only if that one is short
 * too, starts with a blank cell, and the two make exactly the header's cell count. Only blank text
 * moves, so no value changes. The joined records are counted; every other short record rejects the
 * file.
 *
 * <p>A rejection can come after rows were handed over, because a problem late in the file is only
 * found there. The caller must therefore treat rows as provisional until the read completes.
 */
public final class CsvFileReader {

  private static final char BYTE_ORDER_MARK = '﻿';
  private static final String NOTE_PREFIX = "NOTE:-";
  private static final CSVFormat RFC_4180 =
      CSVFormat.RFC4180.builder().setIgnoreEmptyLines(true).get();

  private CsvFileReader() {}

  /**
   * Reads the file and passes every data record's selected cells to {@code rows}, in file order.
   *
   * @return the number of data records and footer records, or why the file is rejected
   */
  public static Outcome read(
      InputStream content, SourceContract.Csv contract, Consumer<CsvRow> rows) {
    try (Reader reader = withoutByteOrderMark(strictUtf8(content));
        CSVParser parser = RFC_4180.parse(reader)) {
      Iterator<CSVRecord> records =
          parser.stream().filter(record -> !isBlankLine(record)).iterator();
      if (!records.hasNext()) {
        return rejected(ErrorCode.EMPTY_FILE, "The file is empty");
      }
      CSVRecord headerRecord = records.next();
      if (hasNul(headerRecord)) {
        return rejected(ErrorCode.MALFORMED_CSV, "The header has a NUL character (U+0000)");
      }
      CsvHeader.Resolution resolution = CsvHeader.resolve(headerRecord.toList(), contract.fields());
      if (resolution instanceof CsvHeader.Resolution.Rejected rejected) {
        return new Outcome.Rejected(rejected.rejection());
      }
      CsvHeader header = ((CsvHeader.Resolution.Resolved) resolution).header();
      long count = 0;
      long joined = 0;
      List<Long> footers = new ArrayList<>();
      while (records.hasNext()) {
        CSVRecord record = records.next();
        // The header is record 1 (LLD section 4.2); blank lines are not records. A held-back
        // footer record is a record of the file but not a data record.
        long recordNumber = count + footers.size() + 2;
        if (hasNul(record)) {
          return rejected(
              ErrorCode.MALFORMED_CSV, "Record " + recordNumber + " has a NUL character (U+0000)");
        }
        if (contract.footer() == FooterRule.BSE_NOTE && isNote(record, header)) {
          footers.add(recordNumber);
          continue;
        }
        if (!footers.isEmpty()) {
          // A footer is only trailing: a data record after it makes it a short record.
          return cellCountMismatch(footers.getFirst(), 1, header);
        }
        List<String> cells = record.toList();
        if (cells.size() < header.columnCount() && records.hasNext()) {
          // Without a join the file is rejected below, so the record read here is never lost.
          CSVRecord next = records.next();
          if (isRestOf(record, next, header)) {
            cells = joined(record, next);
            joined++;
          }
        }
        if (cells.size() != header.columnCount()) {
          return cellCountMismatch(recordNumber, cells.size(), header);
        }
        count++;
        rows.accept(new CsvRow(recordNumber, selected(cells, header)));
      }
      if (count == 0) {
        return rejected(ErrorCode.EMPTY_FILE, "The file has a header and no data record");
      }
      return new Outcome.Completed(count, footers.size(), joined);
    } catch (CharacterCodingException e) {
      return notUtf8();
    } catch (IOException | UncheckedIOException e) {
      // Commons CSV reports broken quoting, and an undecodable byte met while iterating, as I/O
      // failures; the content itself is in memory, so nothing else can fail here.
      return e.getCause() instanceof CharacterCodingException
          ? notUtf8()
          : rejected(ErrorCode.MALFORMED_CSV, "The file is not valid CSV: broken quoting");
    }
  }

  private static boolean isNote(CSVRecord record, CsvHeader header) {
    return header.columnCount() != 1
        && record.size() == 1
        && record.get(0).strip().startsWith(NOTE_PREFIX);
  }

  /**
   * Returns whether {@code next} is the rest of a record that a line break split in a cell's blank
   * padding. A full record with a blank first cell is never a rest: the security code is optional.
   */
  private static boolean isRestOf(CSVRecord record, CSVRecord next, CsvHeader header) {
    return next.size() < header.columnCount()
        && record.size() + next.size() - 1 == header.columnCount()
        && next.get(0).isBlank()
        && !hasNul(next);
  }

  /** Joins a split record, with the line break back in the cell it split. */
  private static List<String> joined(CSVRecord record, CSVRecord rest) {
    List<String> cells = new ArrayList<>(record.toList());
    cells.set(cells.size() - 1, cells.getLast() + "\n" + rest.get(0));
    cells.addAll(rest.toList().subList(1, rest.size()));
    return cells;
  }

  private static Outcome cellCountMismatch(long recordNumber, int cells, CsvHeader header) {
    return rejected(
        ErrorCode.MALFORMED_CSV,
        "Record "
            + recordNumber
            + " has "
            + cells
            + " cells, but the header has "
            + header.columnCount());
  }

  /** PostgreSQL text and JSONB cannot store U+0000, so a file holding it is malformed (AJ-6). */
  private static boolean hasNul(CSVRecord record) {
    return record.stream().anyMatch(cell -> cell.indexOf('\0') >= 0);
  }

  private static Map<String, CsvCell> selected(List<String> record, CsvHeader header) {
    Map<String, CsvCell> cells = new HashMap<>();
    header
        .positions()
        .forEach((field, column) -> cells.put(field, new CsvCell(column + 1, record.get(column))));
    return cells;
  }

  /**
   * Returns whether a record is a line holding only whitespace, which counts as blank (LLD section
   * 5.1). A record with more than one cell has a separator, so it is never blank. A line holding
   * only a quoted empty cell ({@code ""}) is blank too; a single cell could never match a
   * multi-column header anyway.
   */
  private static boolean isBlankLine(CSVRecord record) {
    return record.size() == 1 && record.get(0).isBlank();
  }

  private static Reader strictUtf8(InputStream content) {
    return new InputStreamReader(
        content,
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT));
  }

  private static Reader withoutByteOrderMark(Reader reader) throws IOException {
    PushbackReader pushback = new PushbackReader(reader, 1);
    int first = pushback.read();
    if (first != -1 && first != BYTE_ORDER_MARK) {
      pushback.unread(first);
    }
    return pushback;
  }

  private static Outcome notUtf8() {
    return rejected(ErrorCode.MALFORMED_CSV, "The file is not valid UTF-8");
  }

  private static Outcome rejected(ErrorCode code, String detail) {
    return new Outcome.Rejected(new FileRejection(code, detail));
  }

  /** The outcome of reading a file. */
  public sealed interface Outcome {

    /**
     * Every record was read and handed over.
     *
     * @param rowCount the data records
     * @param footerRecords the trailing footer records skipped under the contract's footer rule
     * @param joinedRecords the data records, among {@code rowCount}, joined from two lines
     */
    record Completed(long rowCount, long footerRecords, long joinedRecords) implements Outcome {

      /** Creates an outcome for a file without joined records. */
      public Completed(long rowCount, long footerRecords) {
        this(rowCount, footerRecords, 0);
      }

      /** Creates an outcome for a file without footer records. */
      public Completed(long rowCount) {
        this(rowCount, 0);
      }
    }

    /** The file is rejected; rows handed over before must be discarded. */
    record Rejected(FileRejection rejection) implements Outcome {}
  }
}
