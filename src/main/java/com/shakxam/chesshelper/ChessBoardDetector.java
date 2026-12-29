package com.shakxam.chesshelper;

import android.graphics.Bitmap;
import android.graphics.Color;

public class ChessBoardDetector {

    public static class Board {
        public final int left;
        public final int top;
        public final int size;

        public Board(int left, int top, int size) {
            this.left = left;
            this.top = top;
            this.size = size;
        }

        public int squareSize() {
            return size / 8;
        }
    }

    public Board detect(Bitmap bitmap) {
        if (bitmap == null) {
            return null;
        }

        int width = bitmap.getWidth();
        int height = bitmap.getHeight();

        /*
         * Start with a grid of possible square sizes.
         * This is deliberately conservative for the first test.
         */
        int minSize = Math.min(width, height) / 5;
        int maxSize = Math.min(width, height) * 4 / 5;

        for (int boardSize = minSize; boardSize <= maxSize; boardSize += 8) {

            int step = Math.max(8, boardSize / 32);

            for (int top = 0; top + boardSize <= height; top += step) {

                for (int left = 0; left + boardSize <= width; left += step) {

                    if (looksLikeChessBoard(
                            bitmap,
                            left,
                            top,
                            boardSize)) {

                        return new Board(
                                left,
                                top,
                                boardSize
                        );
                    }
                }
            }
        }

        return null;
    }

    private boolean looksLikeChessBoard(
            Bitmap bitmap,
            int left,
            int top,
            int size) {

        int square = size / 8;

        if (square < 5) {
            return false;
        }

        int alternatingScore = 0;
        int samples = 0;

        /*
         * Check the centres of the 64 squares.
         *
         * A chessboard should have alternating light/dark
         * squares, so neighbouring squares should have
         * noticeably different average brightness.
         */
        for (int row = 0; row < 8; row++) {

            for (int col = 0; col < 8; col++) {

                int x =
                        left +
                        col * square +
                        square / 2;

                int y =
                        top +
                        row * square +
                        square / 2;

                if (x >= bitmap.getWidth()
                        || y >= bitmap.getHeight()) {
                    return false;
                }

                int current =
                        brightness(bitmap.getPixel(x, y));

                if (col < 7) {

                    int nx =
                            left +
                            (col + 1) * square +
                            square / 2;

                    int neighbour =
                            brightness(
                                    bitmap.getPixel(nx, y)
                            );

                    if (Math.abs(current - neighbour) > 15) {
                        alternatingScore++;
                    }

                    samples++;
                }
            }
        }

        if (samples == 0) {
            return false;
        }

        /*
         * Require a reasonable amount of alternating contrast.
         */
        return alternatingScore >= samples * 0.55;
    }

    private int brightness(int color) {

        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);

        return (r * 299 + g * 587 + b * 114) / 1000;
    }
}
