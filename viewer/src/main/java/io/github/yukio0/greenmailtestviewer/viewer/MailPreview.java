package io.github.yukio0.greenmailtestviewer.viewer;

import io.github.yukio0.greenmailtestviewer.viewer.Records.MailSummary;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * The part of the body of a mail that the list shows: its start, or the part around the first
 * search term found in it when the start would not show it.
 */
final class MailPreview {

  static final int LENGTH = 160;

  static final int CONTEXT = 40;

  private MailPreview() {}

  static String of(MailSummary summary, List<String> terms) {
    return ofText(searchedBody(summary, terms), terms);
  }

  // The text body, or the text of the HTML body when it differs and only it has a term.
  private static String searchedBody(MailSummary summary, List<String> terms) {
    String body = summary.bodyText();
    String html = summary.otherHtmlText();
    if (html != null
        && !terms.isEmpty()
        && (body == null || firstMatch(composed(body), terms) < 0)
        && firstMatch(composed(html), terms) >= 0) {
      return html;
    }
    return body;
  }

  static String ofText(String body, List<String> terms) {
    return body == null ? null : preview(composed(body), terms);
  }

  private static String preview(String body, List<String> terms) {
    int match = firstMatch(body, terms);
    int start = 0;
    if (match >= 0 && match + longest(terms) > LENGTH) {
      start = match - CONTEXT;
    }
    start = Math.max(0, start);
    if (start > 0 && Character.isLowSurrogate(body.charAt(start))) {
      start++;
    }
    int end = Math.min(body.length(), start + LENGTH);
    if (end < body.length() && Character.isHighSurrogate(body.charAt(end - 1))) {
      end--;
    }
    return (start > 0 ? "…" : "") + body.substring(start, end);
  }

  // Composed as the search composes the texts, so that the place of a term fits the text shown.
  private static String composed(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFC);
  }

  private static int firstMatch(String text, List<String> terms) {
    String lowerCase = text.toLowerCase(Locale.ROOT);
    int first = -1;
    for (String term : terms) {
      int found = lowerCase.indexOf(term);
      if (found >= 0 && (first < 0 || found < first)) {
        first = found;
      }
    }
    if (first < 0 || lowerCase.length() == text.length()) {
      return first;
    }
    return indexInOriginal(text, first);
  }

  private static int indexInOriginal(String text, int lowerCaseIndex) {
    int lowerCaseEnd = 0;
    for (int i = 0; i < text.length(); ) {
      int codePoint = text.codePointAt(i);
      lowerCaseEnd += new String(Character.toChars(codePoint)).toLowerCase(Locale.ROOT).length();
      if (lowerCaseIndex < lowerCaseEnd) {
        return i;
      }
      i += Character.charCount(codePoint);
    }
    return text.length();
  }

  private static int longest(List<String> terms) {
    int longest = 0;
    for (String term : terms) {
      longest = Math.max(longest, term.length());
    }
    return longest;
  }
}
