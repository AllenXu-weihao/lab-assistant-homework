package cn.edu.nwpu.labassistant.knowledge;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * P1 切分：600 字、重叠 100。字数按 Unicode 码点计，换行不计入。
 */
public final class P1Chunker {

    public static final int CHUNK_SIZE = 600;
    public static final int OVERLAP = 100;
    public static final String PROFILE = "P1";

    private P1Chunker() {
    }

    public static List<String> chunk(String body) {
        String normalized = normalize(body);
        Deque<Piece> pending = new ArrayDeque<>();
        for (String paragraph : splitParagraphs(normalized)) {
            if (count(paragraph) == 0) {
                continue;
            }
            pending.add(new Piece(paragraph, true));
        }

        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean hasNew = false;
        int guard = Math.max(32, normalized.length() * 4 + 8);
        while (!pending.isEmpty()) {
            if (guard-- <= 0) {
                throw new IllegalStateException("切分未能结束");
            }
            Piece piece = pending.peek();
            int room = CHUNK_SIZE - count(current);
            if (count(piece.text()) <= room) {
                append(current, piece);
                hasNew = true;
                pending.poll();
                continue;
            }
            if (hasNew) {
                chunks.add(current.toString());
                current = new StringBuilder(suffix(current.toString(), OVERLAP));
                hasNew = false;
                continue;
            }
            int limit = current.isEmpty() ? CHUNK_SIZE : Math.max(room, 1);
            List<String> parts = splitToFit(piece.text(), limit);
            pending.poll();
            for (int i = parts.size() - 1; i >= 0; i--) {
                pending.addFirst(new Piece(parts.get(i), i == 0 && piece.newParagraph()));
            }
        }
        if (hasNew && count(current) > 0) {
            chunks.add(current.toString());
        }
        return List.copyOf(chunks);
    }

    public static String chunkCode(String docCode, String version, int seqNo) {
        return docCode + ":" + version + ":" + String.format("%03d", seqNo);
    }

    static int count(CharSequence text) {
        int total = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = Character.codePointAt(text, i);
            if (cp != '\n' && cp != '\r') {
                total++;
            }
            i += Character.charCount(cp);
        }
        return total;
    }

    private static void append(StringBuilder current, Piece piece) {
        if (!current.isEmpty() && piece.newParagraph()) {
            current.append("\n\n");
        }
        current.append(piece.text());
    }

    private static String normalize(String body) {
        String text = body == null ? "" : body;
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static List<String> splitParagraphs(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        String[] parts = text.split("\n\n+", -1);
        List<String> paragraphs = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty() && count(part) > 0) {
                paragraphs.add(part);
            }
        }
        return paragraphs;
    }

    private static List<String> splitToFit(String text, int max) {
        if (max < 1) {
            throw new IllegalArgumentException("切分长度必须大于 0");
        }
        if (count(text) <= max) {
            return List.of(text);
        }
        List<String> sentences = splitSentences(text);
        List<String> pieces = new ArrayList<>();
        StringBuilder packed = new StringBuilder();
        for (String sentence : sentences) {
            if (count(sentence) > max) {
                if (count(packed) > 0) {
                    pieces.add(packed.toString());
                    packed.setLength(0);
                }
                pieces.addAll(hardCut(sentence, max));
                continue;
            }
            if (count(packed) > 0 && count(packed) + count(sentence) > max) {
                pieces.add(packed.toString());
                packed.setLength(0);
            }
            packed.append(sentence);
        }
        if (count(packed) > 0) {
            pieces.add(packed.toString());
        }
        return pieces;
    }

    private static List<String> splitSentences(String text) {
        List<String> sentences = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            current.appendCodePoint(cp);
            if (cp == '。' || cp == '！' || cp == '？') {
                sentences.add(current.toString());
                current.setLength(0);
            }
            i += Character.charCount(cp);
        }
        if (current.length() > 0) {
            sentences.add(current.toString());
        }
        return sentences;
    }

    private static List<String> hardCut(String text, int max) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int counted = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            boolean counts = cp != '\n' && cp != '\r';
            if (counts && counted == max) {
                parts.add(current.toString());
                current.setLength(0);
                counted = 0;
            }
            current.appendCodePoint(cp);
            if (counts) {
                counted++;
            }
            i += Character.charCount(cp);
        }
        if (current.length() > 0) {
            parts.add(current.toString());
        }
        return parts;
    }

    static String suffix(String text, int countedChars) {
        if (countedChars <= 0 || text.isEmpty()) {
            return "";
        }
        int seen = 0;
        int start = 0;
        for (int i = text.length(); i > 0; ) {
            int cp = text.codePointBefore(i);
            i -= Character.charCount(cp);
            start = i;
            if (cp != '\n' && cp != '\r') {
                seen++;
                if (seen >= countedChars) {
                    break;
                }
            }
        }
        return text.substring(start);
    }

    private record Piece(String text, boolean newParagraph) {
    }
}
