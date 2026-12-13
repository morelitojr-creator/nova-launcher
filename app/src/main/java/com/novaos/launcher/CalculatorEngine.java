package com.novaos.launcher;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Small expression evaluator with normal operator precedence. It is deliberately independent
 * of Android so the arithmetic can be checked with plain Java.
 */
final class CalculatorEngine {
    static final class Result {
        final boolean ok;
        final String text;

        private Result(boolean ok, String text) {
            this.ok = ok;
            this.text = text;
        }
    }

    private CalculatorEngine() { }

    static Result evaluate(String expression) {
        if (expression == null || expression.trim().isEmpty()) {
            return error("Enter a number");
        }
        try {
            Parser parser = new Parser(expression);
            double value = parser.parseExpression();
            parser.skipSpaces();
            if (!parser.atEnd()) return error("Check the expression");
            if (Double.isNaN(value) || Double.isInfinite(value)) return error("Number is too large");
            return new Result(true, format(value));
        } catch (DivideByZero ignored) {
            return error("Can't divide by zero");
        } catch (BadExpression ignored) {
            return error("Check the expression");
        } catch (NumberFormatException ignored) {
            return error("Check the expression");
        }
    }

    static String format(double value) {
        if (Math.abs(value) < 1e-12) value = 0d;
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        BigDecimal rounded = BigDecimal.valueOf(value)
                .setScale(10, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        String text = rounded.toPlainString();
        if (text.length() > 18) {
            text = BigDecimal.valueOf(value)
                    .round(new MathContext(12, RoundingMode.HALF_UP))
                    .stripTrailingZeros()
                    .toPlainString();
        }
        if (text.length() > 22) {
            text = String.format(Locale.US, "%.8e", value);
        }
        return text;
    }

    private static Result error(String message) {
        return new Result(false, message);
    }

    private static final class BadExpression extends RuntimeException {
        BadExpression() { super(); }
    }

    private static final class DivideByZero extends RuntimeException {
        DivideByZero() { super(); }
    }

    private static final class Parser {
        private final String source;
        private int position;

        Parser(String source) {
            this.source = source
                    .replace('\u2212', '-')
                    .replace('\u00d7', '*')
                    .replace('\u00f7', '/');
        }

        boolean atEnd() {
            return position >= source.length();
        }

        void skipSpaces() {
            while (position < source.length() && Character.isWhitespace(source.charAt(position))) {
                position++;
            }
        }

        double parseExpression() {
            double value = parseTerm();
            while (true) {
                skipSpaces();
                if (take('+')) value += parseTerm();
                else if (take('-')) value -= parseTerm();
                else return value;
            }
        }

        private double parseTerm() {
            double value = parseFactor();
            while (true) {
                skipSpaces();
                if (take('*')) value *= parseFactor();
                else if (take('/')) {
                    double divisor = parseFactor();
                    if (divisor == 0d) throw new DivideByZero();
                    value /= divisor;
                } else return value;
            }
        }

        private double parseFactor() {
            skipSpaces();
            if (take('+')) return parseFactor();
            if (take('-')) return -parseFactor();
            double value = parsePrimary();
            while (true) {
                skipSpaces();
                if (!take('%')) return value;
                value /= 100d;
            }
        }

        private double parsePrimary() {
            skipSpaces();
            if (take('(')) {
                double value = parseExpression();
                if (!take(')')) throw new BadExpression();
                return value;
            }
            int start = position;
            boolean dot = false;
            while (position < source.length()) {
                char c = source.charAt(position);
                if (c >= '0' && c <= '9') {
                    position++;
                } else if (c == '.' && !dot) {
                    dot = true;
                    position++;
                } else {
                    break;
                }
            }
            if (start == position) throw new BadExpression();
            String number = source.substring(start, position);
            if (".".equals(number)) throw new BadExpression();
            return Double.parseDouble(number);
        }

        private boolean take(char expected) {
            skipSpaces();
            if (position < source.length() && source.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }
    }
}
