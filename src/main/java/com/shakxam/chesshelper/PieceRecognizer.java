package com.shakxam.chesshelper;

import android.graphics.Bitmap;
import android.graphics.Color;

public class PieceRecognizer {

    public static class Result {
        public final String fen;
        public final int occupiedSquares;

        public Result(String fen, int occupiedSquares) {
            this.fen = fen;
            this.occupiedSquares = occupiedSquares;
        }
    }

    public Result recognize(Bitmap bitmap, ChessBoardDetector.Board board) {
        if (bitmap == null || board == null) return null;

        int square = board.squareSize();
        if (square < 12) return null;

        StringBuilder fen = new StringBuilder();
        int occupied = 0;

        for (int row = 0; row < 8; row++) {
            int empty = 0;

            for (int col = 0; col < 8; col++) {
                int left = board.left + col * square;
                int top = board.top + row * square;

                double center = averageBrightness(bitmap, left, top, square);
                double edge = edgeDifference(bitmap, left, top, square);

                boolean hasPiece = edge > 9.0 && center > 35.0 && center < 225.0;

                if (hasPiece) {
                    occupied++;
                    // Phase 3a: occupancy/FEN skeleton.
                    // Piece identity is deliberately left unknown until
                    // calibrated against the actual board piece set.
                    if (empty > 0) {
                        fen.append(empty);
                        empty = 0;
                    }
                    fen.append('?');
                } else {
                    empty++;
                }
            }

            if (empty > 0) fen.append(empty);
            if (row < 7) fen.append('/');
        }

        return new Result(fen.toString(), occupied);
    }

    private double averageBrightness(Bitmap b, int left, int top, int size) {
        int margin = Math.max(2, size / 5);
        int sum = 0;
        int count = 0;

        for (int y = top + margin; y < top + size - margin; y += 3) {
            for (int x = left + margin; x < left + size - margin; x += 3) {
                if (x >= 0 && y >= 0 && x < b.getWidth() && y < b.getHeight()) {
                    sum += brightness(b.getPixel(x, y));
                    count++;
                }
            }
        }
        return count == 0 ? 0 : (double) sum / count;
    }

    private double edgeDifference(Bitmap b, int left, int top, int size) {
        int margin = Math.max(3, size / 6);
        int step = Math.max(2, size / 10);
        double sum = 0;
        int count = 0;

        for (int y = top + margin; y < top + size - margin; y += step) {
            for (int x = left + margin; x < left + size - margin; x += step) {
                int c = brightness(b.getPixel(x, y));
                int r = brightness(b.getPixel(Math.min(b.getWidth()-1, x + step), y));
                int d = brightness(b.getPixel(x, Math.min(b.getHeight()-1, y + step)));
                sum += Math.abs(c - r) + Math.abs(c - d);
                count += 2;
            }
        }
        return count == 0 ? 0 : sum / count;
    }

    private int brightness(int color) {
        return (Color.red(color) * 299
                + Color.green(color) * 587
                + Color.blue(color) * 114) / 1000;
    }
}
