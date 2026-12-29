package com.shakxam.chesshelper;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Phase 3b piece recognizer.
 *
 * The recognizer is deliberately adaptive instead of depending on one fixed
 * chess-piece image set. When it sees the normal 32-piece starting position,
 * it learns the visual appearance of the 12 piece/color classes from the
 * actual board on screen. Later frames are classified against those learned
 * templates.
 */
public class PieceRecognizer {

    private static final String PREFS = "piece_recognizer";
    private static final String KEY_TEMPLATES = "templates_v1";

    private static final int FEATURE_SIZE = 12;
    private static final int FEATURE_COUNT = FEATURE_SIZE * FEATURE_SIZE;
    private static final int CLASS_COUNT = 12;

    // Class order: black/white R,N,B,Q,K,P.
    private static final String[] CLASS_NAMES = {
            "r", "n", "b", "q", "k", "p",
            "R", "N", "B", "Q", "K", "P"
    };

    private final SharedPreferences preferences;
    private final float[][] templates = new float[CLASS_COUNT][FEATURE_COUNT];
    private final int[] templateCounts = new int[CLASS_COUNT];

    private boolean calibrated = false;
    private int lastCalibrationOccupied = -1;

    public static class Result {
        public final String fen;
        public final int occupiedSquares;
        public final boolean calibrated;
        public final int recognizedPieces;

        public Result(String fen, int occupiedSquares) {
            this(fen, occupiedSquares, false, 0);
        }

        public Result(
                String fen,
                int occupiedSquares,
                boolean calibrated,
                int recognizedPieces) {
            this.fen = fen;
            this.occupiedSquares = occupiedSquares;
            this.calibrated = calibrated;
            this.recognizedPieces = recognizedPieces;
        }
    }

    public PieceRecognizer(Context context) {
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadTemplates();
    }

    public Result recognize(Bitmap bitmap, ChessBoardDetector.Board board) {
        if (bitmap == null || board == null) return null;

        int square = board.squareSize();
        if (square < 12) return null;

        boolean[][] occupied = new boolean[8][8];
        int occupiedCount = 0;

        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                int left = board.left + col * square;
                int top = board.top + row * square;

                double center = averageBrightness(bitmap, left, top, square);
                double edge = edgeDifference(bitmap, left, top, square);

                boolean hasPiece =
                        edge > 9.0 &&
                        center > 35.0 &&
                        center < 225.0;

                occupied[row][col] = hasPiece;
                if (hasPiece) occupiedCount++;
            }
        }

        // The generic occupancy test can miss a few anti-aliased pieces, so
        // calibration uses a tolerant starting-position check rather than
        // requiring all 32 squares to pass the occupancy threshold.
        // BoardDetector already confirmed this is an 8x8 chessboard. For the first
        // calibration, directly try the canonical 32 starting squares instead of
        // depending on the separate occupancy heuristic.
        if (!calibrated) {
            if (calibrateFromStartingPosition(bitmap, board)) {
                lastCalibrationOccupied = occupiedCount;
            }
        }

        StringBuilder fen = new StringBuilder();
        int recognizedPieces = 0;

        for (int row = 0; row < 8; row++) {
            int empty = 0;

            for (int col = 0; col < 8; col++) {
                if (!occupied[row][col]) {
                    empty++;
                    continue;
                }

                if (empty > 0) {
                    fen.append(empty);
                    empty = 0;
                }

                String piece = calibrated
                        ? classify(bitmap, board, row, col)
                        : "?";

                if ("?".equals(piece)) {
                    fen.append("?");
                } else {
                    fen.append(piece);
                    recognizedPieces++;
                }
            }

            if (empty > 0) fen.append(empty);
            if (row < 7) fen.append('/');
        }

        return new Result(
                fen.toString(),
                occupiedCount,
                calibrated,
                recognizedPieces
        );
    }

    private boolean calibrateFromStartingPosition(
            Bitmap bitmap,
            ChessBoardDetector.Board board) {

        int square = board.squareSize();
        if (square < 12) return false;

        float[][] learned = new float[CLASS_COUNT][FEATURE_COUNT];
        int[] counts = new int[CLASS_COUNT];

        // The detector's board geometry is the source of truth. Learn the
        // 12 visual classes from the known starting layout.
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                int classIndex = startingClass(row, col);
                if (classIndex < 0) continue;

                int left = board.left + col * square;
                int top = board.top + row * square;
                float[] feature = extractFeature(bitmap, left, top, square);

                for (int i = 0; i < FEATURE_COUNT; i++) {
                    learned[classIndex][i] += feature[i];
                }
                counts[classIndex]++;
            }
        }

        for (int i = 0; i < CLASS_COUNT; i++) {
            if (counts[i] == 0) return false;
            for (int j = 0; j < FEATURE_COUNT; j++) {
                learned[i][j] /= counts[i];
            }
        }

        for (int i = 0; i < CLASS_COUNT; i++) {
            System.arraycopy(learned[i], 0, templates[i], 0, FEATURE_COUNT);
            templateCounts[i] = counts[i];
        }

        calibrated = true;
        saveTemplates();
        return true;
    }


    private boolean calibrate(
            Bitmap bitmap,
            ChessBoardDetector.Board board,
            boolean[][] occupied) {

        int square = board.squareSize();
        if (square < 12) return false;

        float[][] learned = new float[CLASS_COUNT][FEATURE_COUNT];
        int[] counts = new int[CLASS_COUNT];

        /*
         * Try the normal orientation first and its 180-degree equivalent.
         * We choose the orientation whose white pieces have the more positive
         * foreground contrast. This matches the usual light-vs-dark chess
         * piece rendering while still allowing the board to be flipped.
         */
        float normalWhite = 0;
        float normalBlack = 0;
        float flippedWhite = 0;
        float flippedBlack = 0;

        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                int classIndex = startingClass(row, col);
                if (classIndex < 0) continue;

                int left = board.left + col * square;
                int top = board.top + row * square;
                float contrast = foregroundContrast(bitmap, left, top, square);

                if (classIndex >= 6) normalWhite += contrast;
                else normalBlack += contrast;

                int flippedRow = 7 - row;
                int flippedCol = 7 - col;
                int flippedClass = startingClass(flippedRow, flippedCol);

                if (flippedClass >= 6) flippedWhite += contrast;
                else if (flippedClass >= 0) flippedBlack += contrast;
            }
        }

        boolean flipped =
                (flippedWhite - flippedBlack) >
                (normalWhite - normalBlack);

        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                // Once a starting-position candidate is found, sample all
                // known starting squares directly. This avoids losing a class
                // just because the occupancy heuristic missed one piece.
                if (startingClass(row, col) < 0) continue;

                int sampleRow = flipped ? 7 - row : row;
                int sampleCol = flipped ? 7 - col : col;

                int classIndex = startingClass(sampleRow, sampleCol);
                if (classIndex < 0) continue;

                int left = board.left + col * square;
                int top = board.top + row * square;

                float[] feature = extractFeature(
                        bitmap, left, top, square);

                for (int i = 0; i < FEATURE_COUNT; i++) {
                    learned[classIndex][i] += feature[i];
                }
                counts[classIndex]++;
            }
        }

        for (int i = 0; i < CLASS_COUNT; i++) {
            if (counts[i] == 0) return false;

            for (int j = 0; j < FEATURE_COUNT; j++) {
                learned[i][j] /= counts[i];
            }
        }

        for (int i = 0; i < CLASS_COUNT; i++) {
            System.arraycopy(
                    learned[i], 0, templates[i], 0, FEATURE_COUNT);
            templateCounts[i] = counts[i];
        }

        calibrated = true;
        saveTemplates();
        return true;
    }

    private int startingClass(int row, int col) {
        if (row == 1) return 5; // black pawn
        if (row == 6) return 11; // white pawn

        if (row == 0) {
            switch (col) {
                case 0:
                case 7: return 0; // black rook
                case 1:
                case 6: return 1; // black knight
                case 2:
                case 5: return 2; // black bishop
                case 3: return 3; // black queen
                case 4: return 4; // black king
                default: return -1;
            }
        }

        if (row == 7) {
            switch (col) {
                case 0:
                case 7: return 6; // white rook
                case 1:
                case 6: return 7; // white knight
                case 2:
                case 5: return 8; // white bishop
                case 3: return 9; // white queen
                case 4: return 10; // white king
                default: return -1;
            }
        }

        return -1;
    }

    private String classify(
            Bitmap bitmap,
            ChessBoardDetector.Board board,
            int row,
            int col) {

        int square = board.squareSize();
        float[] feature = extractFeature(
                bitmap,
                board.left + col * square,
                board.top + row * square,
                square);

        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        double secondDistance = Double.MAX_VALUE;

        for (int classIndex = 0; classIndex < CLASS_COUNT; classIndex++) {
            if (templateCounts[classIndex] == 0) continue;

            double distance = featureDistance(
                    feature, templates[classIndex]);

            if (distance < bestDistance) {
                secondDistance = bestDistance;
                bestDistance = distance;
                best = classIndex;
            } else if (distance < secondDistance) {
                secondDistance = distance;
            }
        }

        // Reject uncertain matches instead of inventing a piece.
        if (best < 0) return "?";

        double margin = secondDistance - bestDistance;
        if (bestDistance > 0.42 || margin < 0.035) {
            return "?";
        }

        return CLASS_NAMES[best];
    }

    private float[] extractFeature(
            Bitmap bitmap,
            int left,
            int top,
            int size) {

        float[] feature = new float[FEATURE_COUNT];

        int margin = Math.max(2, size / 8);
        int inner = Math.max(2, size - 2 * margin);

        int borderSamples = 0;
        float borderSum = 0;

        for (int i = 0; i < FEATURE_SIZE; i++) {
            int x = left + margin +
                    (int) ((i + 0.5f) * inner / FEATURE_SIZE);
            int yTop = top + margin;
            int yBottom = top + margin + inner - 1;

            if (valid(bitmap, x, yTop)) {
                borderSum += brightness(bitmap.getPixel(x, yTop));
                borderSamples++;
            }
            if (valid(bitmap, x, yBottom)) {
                borderSum += brightness(bitmap.getPixel(x, yBottom));
                borderSamples++;
            }

            int y = top + margin +
                    (int) ((i + 0.5f) * inner / FEATURE_SIZE);
            int xLeft = left + margin;
            int xRight = left + margin + inner - 1;

            if (valid(bitmap, xLeft, y)) {
                borderSum += brightness(bitmap.getPixel(xLeft, y));
                borderSamples++;
            }
            if (valid(bitmap, xRight, y)) {
                borderSum += brightness(bitmap.getPixel(xRight, y));
                borderSamples++;
            }
        }

        float background =
                borderSamples == 0 ? 128f : borderSum / borderSamples;

        for (int gy = 0; gy < FEATURE_SIZE; gy++) {
            for (int gx = 0; gx < FEATURE_SIZE; gx++) {
                int x = left + margin +
                        (int) ((gx + 0.5f) * inner / FEATURE_SIZE);
                int y = top + margin +
                        (int) ((gy + 0.5f) * inner / FEATURE_SIZE);

                float value = background;

                if (valid(bitmap, x, y)) {
                    value = brightness(bitmap.getPixel(x, y));
                }

                // Keep foreground polarity while reducing board-square bias.
                feature[gy * FEATURE_SIZE + gx] =
                        clamp((value - background) / 128f);
            }
        }

        return feature;
    }

    private double featureDistance(float[] a, float[] b) {
        double sum = 0;

        for (int i = 0; i < FEATURE_COUNT; i++) {
            double d = a[i] - b[i];
            sum += d * d;
        }

        return Math.sqrt(sum / FEATURE_COUNT);
    }

    private float foregroundContrast(
            Bitmap bitmap,
            int left,
            int top,
            int size) {

        int margin = Math.max(2, size / 8);
        int centerMargin = Math.max(3, size / 4);

        double borderSum = 0;
        int borderCount = 0;

        for (int i = 0; i < 8; i++) {
            int x = left + margin +
                    (int) ((i + 0.5) * (size - 2 * margin) / 8.0);

            int y1 = top + margin;
            int y2 = top + size - margin - 1;

            if (valid(bitmap, x, y1)) {
                borderSum += brightness(bitmap.getPixel(x, y1));
                borderCount++;
            }
            if (valid(bitmap, x, y2)) {
                borderSum += brightness(bitmap.getPixel(x, y2));
                borderCount++;
            }
        }

        double centerSum = 0;
        int centerCount = 0;

        for (int y = top + centerMargin;
             y < top + size - centerMargin;
             y += Math.max(2, size / 8)) {

            for (int x = left + centerMargin;
                 x < left + size - centerMargin;
                 x += Math.max(2, size / 8)) {

                if (valid(bitmap, x, y)) {
                    centerSum += brightness(bitmap.getPixel(x, y));
                    centerCount++;
                }
            }
        }

        if (borderCount == 0 || centerCount == 0) return 0;

        return (float) (
                centerSum / centerCount -
                borderSum / borderCount
        );
    }

    private double averageBrightness(
            Bitmap bitmap,
            int left,
            int top,
            int size) {

        int margin = Math.max(2, size / 5);
        int sum = 0;
        int count = 0;

        for (int y = top + margin;
             y < top + size - margin;
             y += 3) {

            for (int x = left + margin;
                 x < left + size - margin;
                 x += 3) {

                if (valid(bitmap, x, y)) {
                    sum += brightness(bitmap.getPixel(x, y));
                    count++;
                }
            }
        }

        return count == 0 ? 0 : (double) sum / count;
    }

    private double edgeDifference(
            Bitmap bitmap,
            int left,
            int top,
            int size) {

        int margin = Math.max(3, size / 6);
        int step = Math.max(2, size / 10);
        double sum = 0;
        int count = 0;

        for (int y = top + margin;
             y < top + size - margin;
             y += step) {

            for (int x = left + margin;
                 x < left + size - margin;
                 x += step) {

                int c = brightness(bitmap.getPixel(x, y));
                int r = brightness(bitmap.getPixel(
                        Math.min(bitmap.getWidth() - 1, x + step), y));
                int d = brightness(bitmap.getPixel(
                        x,
                        Math.min(bitmap.getHeight() - 1, y + step)));

                sum += Math.abs(c - r) + Math.abs(c - d);
                count += 2;
            }
        }

        return count == 0 ? 0 : sum / count;
    }

    private boolean valid(Bitmap bitmap, int x, int y) {
        return x >= 0 &&
                y >= 0 &&
                x < bitmap.getWidth() &&
                y < bitmap.getHeight();
    }

    private float clamp(float value) {
        return Math.max(-1f, Math.min(1f, value));
    }

    private int brightness(int color) {
        return (Color.red(color) * 299
                + Color.green(color) * 587
                + Color.blue(color) * 114) / 1000;
    }

    private void saveTemplates() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);

            out.writeInt(CLASS_COUNT);
            out.writeInt(FEATURE_COUNT);

            for (int i = 0; i < CLASS_COUNT; i++) {
                out.writeInt(templateCounts[i]);
                for (int j = 0; j < FEATURE_COUNT; j++) {
                    out.writeFloat(templates[i][j]);
                }
            }

            out.close();

            preferences.edit()
                    .putString(
                            KEY_TEMPLATES,
                            Base64.encodeToString(
                                    bytes.toByteArray(),
                                    Base64.NO_WRAP))
                    .apply();

        } catch (Exception ignored) {
            // Recognition can continue for this session even if persistence fails.
        }
    }

    private void loadTemplates() {
        String encoded = preferences.getString(KEY_TEMPLATES, null);
        if (encoded == null) return;

        try {
            byte[] bytes = Base64.decode(encoded, Base64.NO_WRAP);
            DataInputStream in =
                    new DataInputStream(new ByteArrayInputStream(bytes));

            int classes = in.readInt();
            int features = in.readInt();

            if (classes != CLASS_COUNT || features != FEATURE_COUNT) {
                return;
            }

            for (int i = 0; i < CLASS_COUNT; i++) {
                templateCounts[i] = in.readInt();
                for (int j = 0; j < FEATURE_COUNT; j++) {
                    templates[i][j] = in.readFloat();
                }
            }

            calibrated = true;
            in.close();

        } catch (Exception ignored) {
            calibrated = false;
        }
    }
}
