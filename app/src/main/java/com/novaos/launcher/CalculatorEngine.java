package com.novaos.launcher;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Expression evaluator: precedence, powers, postfix %/!, functions
 * (trig with DEG/RAD, logs, roots), constants pi/e, implicit
 * multiplication, optional variable x for graphing. Independent of
 * Android so arithmetic can be checked with plain Java.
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
        return evaluate(expression, true, 0, false);
    }

    static Result evaluate(String expression, boolean degrees, double varX, boolean hasVar) {
        Double v = evalValue(expression, degrees, varX, hasVar);
        if (v == null) {
            String err = lastError;
            return error(err == null ? "Error" : err);
        }
        return new Result(true, format(v));
    }

    private static String lastError;

    /** @return value, or null on any parse/domain failure (lastError set). */
    static Double evalValue(String expression, boolean degrees, double varX, boolean hasVar) {
        lastError = null;
        if (expression == null || expression.trim().isEmpty()) {
            lastError = "Error";
            return null;
        }
        try {
            Parser parser = new Parser(expression, degrees, varX, hasVar);
            double value = parser.parseExpression();
            parser.skipSpaces();
            if (!parser.atEnd()) throw new BadExpression();
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                lastError = "Error";
                return null;
            }
            return value;
        } catch (DivideByZero ignored) {
            lastError = "Can't divide by zero";
            return null;
        } catch (BadExpression ignored) {
            lastError = "Error";
            return null;
        } catch (NumberFormatException ignored) {
            lastError = "Error";
            return null;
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

    /** Insert thousands separators into the integer part of a plain decimal. */
    static String group(String plain) {
        if (plain == null || plain.isEmpty()) return plain == null ? "" : plain;
        if (plain.contains("e") || plain.contains("E")) return plain;
        boolean neg = plain.startsWith("-");
        String s = neg ? plain.substring(1) : plain;
        int dot = s.indexOf('.');
        String intPart = dot >= 0 ? s.substring(0, dot) : s;
        String frac = dot >= 0 ? s.substring(dot) : "";
        StringBuilder out = new StringBuilder();
        int len = intPart.length();
        for (int i = 0; i < len; i++) {
            if (i > 0 && (len - i) % 3 == 0) out.append(',');
            out.append(intPart.charAt(i));
        }
        return (neg ? "-" : "") + out.toString() + frac;
    }

    private static Result error(String message) {
        return new Result(false, message);
    }

    private static double factorial(double x) {
        if (x == Math.rint(x)) {
            long n = (long) x;
            if (n < 0) throw new BadExpression();
            if (n > 170) throw new BadExpression();
            double r = 1;
            for (long i = 2; i <= n; i++) r *= i;
            return r;
        }
        return gamma(x + 1);
    }

    // Lanczos approximation (g=7) for x > 0.
    private static double gamma(double x) {
        double[] p = {
                0.99999999999980993, 676.5203681218851, -1259.1392167224028,
                771.32342877765313, -176.61502916214059, 12.507343278686905,
                -0.13857109526572012, 9.9843695780195716e-6, 1.5056327351493116e-7,
        };
        if (x < 0.5) {
            return Math.PI / (Math.sin(Math.PI * x) * gamma(1 - x));
        }
        x -= 1;
        double a = p[0];
        double t = x + 7.5;
        for (int i = 1; i < p.length; i++) a += p[i] / (x + i);
        return Math.sqrt(2 * Math.PI) * Math.pow(t, x + 0.5) * Math.exp(-t) * a;
    }

    private static final class BadExpression extends RuntimeException {
        BadExpression() { super(); }
    }

    private static final class DivideByZero extends RuntimeException {
        DivideByZero() { super(); }
    }

    private static final class Parser {
        private final String source;
        private final boolean degrees;
        private final double varX;
        private final boolean hasVar;
        private int position;

        Parser(String source, boolean degrees, double varX, boolean hasVar) {
            this.source = source
                    .replace('\u2212', '-')
                    .replace('\u00d7', '*')
                    .replace('\u00f7', '/')
                    .replace("\u03c0", "pi")
                    .replace("\u221a", "sqrt")
                    .replace(",", "");
            this.degrees = degrees;
            this.varX = varX;
            this.hasVar = hasVar;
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
            return parseAddSub();
        }

        private double parseAddSub() {
            double value = parseMulDiv();
            while (true) {
                skipSpaces();
                if (take('+')) value += parseMulDiv();
                else if (take('-')) value -= parseMulDiv();
                else return value;
            }
        }

        private double parseMulDiv() {
            double value = parseUnary();
            while (true) {
                skipSpaces();
                if (atEnd()) return value;
                char c = source.charAt(position);
                if (c == '*') {
                    position++;
                    value *= parseUnary();
                } else if (c == '/') {
                    position++;
                    double divisor = parseUnary();
                    if (divisor == 0d) throw new DivideByZero();
                    value /= divisor;
                } else if (c == '(' || (c >= 'a' && c <= 'z')) {
                    value *= parseUnary(); // implicit multiplication
                } else {
                    return value;
                }
            }
        }

        private double parseUnary() {
            skipSpaces();
            if (take('+')) return parseUnary();
            if (take('-')) return -parseUnary();
            return parsePower();
        }

        private double parsePower() {
            double base = parsePostfix();
            skipSpaces();
            if (take('^')) {
                double exp = parseUnary();
                double r = Math.pow(base, exp);
                if (Double.isNaN(r)) throw new BadExpression();
                return r;
            }
            return base;
        }

        private double parsePostfix() {
            double value = parsePrimary();
            while (true) {
                skipSpaces();
                if (take('!')) {
                    value = factorial(value);
                } else if (take('%')) {
                    value /= 100d;
                } else {
                    return value;
                }
            }
        }

        private double parsePrimary() {
            skipSpaces();
            if (take('(')) {
                double value = parseExpression();
                skipSpaces();
                if (!take(')')) throw new BadExpression();
                return value;
            }
            if (position >= source.length()) throw new BadExpression();
            char c0 = source.charAt(position);
            if (c0 >= 'a' && c0 <= 'z') {
                int start = position;
                while (position < source.length()) {
                    char c = source.charAt(position);
                    if (c >= 'a' && c <= 'z') position++;
                    else break;
                }
                String name = source.substring(start, position);
                switch (name) {
                    case "pi":
                        return Math.PI;
                    case "e":
                        return Math.E;
                    case "x":
                        if (!hasVar) throw new BadExpression();
                        return varX;
                    default:
                        break;
                }
                skipSpaces();
                if (!take('(')) throw new BadExpression();
                double arg = parseExpression();
                skipSpaces();
                if (!take(')')) throw new BadExpression();
                return applyFunction(name, arg);
            }
            return parseNumber();
        }

        private double applyFunction(String name, double arg) {
            switch (name) {
                case "sin":
                    return Math.sin(degrees ? Math.toRadians(arg) : arg);
                case "cos":
                    return Math.cos(degrees ? Math.toRadians(arg) : arg);
                case "tan": {
                    double r = degrees ? Math.toRadians(arg) : arg;
                    double v = Math.tan(r);
                    if (Double.isNaN(v) || Double.isInfinite(v)) throw new BadExpression();
                    return v;
                }
                case "asin": {
                    if (arg < -1 || arg > 1) throw new BadExpression();
                    double r = Math.asin(arg);
                    return degrees ? Math.toDegrees(r) : r;
                }
                case "acos": {
                    if (arg < -1 || arg > 1) throw new BadExpression();
                    double r = Math.acos(arg);
                    return degrees ? Math.toDegrees(r) : r;
                }
                case "atan": {
                    double r = Math.atan(arg);
                    return degrees ? Math.toDegrees(r) : r;
                }
                case "sinh":
                    return Math.sinh(arg);
                case "cosh":
                    return Math.cosh(arg);
                case "tanh":
                    return Math.tanh(arg);
                case "ln":
                    if (arg <= 0) throw new BadExpression();
                    return Math.log(arg);
                case "log":
                    if (arg <= 0) throw new BadExpression();
                    return Math.log10(arg);
                case "sqrt":
                    if (arg < 0) throw new BadExpression();
                    return Math.sqrt(arg);
                case "cbrt":
                    return Math.cbrt(arg);
                case "abs":
                    return Math.abs(arg);
                case "exp":
                    return Math.exp(arg);
                default:
                    throw new BadExpression();
            }
        }

        private double parseNumber() {
            int start = position;
            boolean dot = false;
            boolean digits = false;
            while (position < source.length()) {
                char c = source.charAt(position);
                if (c >= '0' && c <= '9') {
                    position++;
                    digits = true;
                } else if (c == '.' && !dot) {
                    dot = true;
                    position++;
                } else {
                    break;
                }
            }
            if (position < source.length()) {
                char c = source.charAt(position);
                if (c == 'e' || c == 'E') {
                    int save = position;
                    position++;
                    if (position < source.length()
                            && (source.charAt(position) == '+' || source.charAt(position) == '-')) {
                        position++;
                    }
                    boolean expDigits = false;
                    while (position < source.length()) {
                        char d = source.charAt(position);
                        if (d >= '0' && d <= '9') {
                            position++;
                            expDigits = true;
                        } else break;
                    }
                    if (!expDigits) position = save;
                }
            }
            if (!digits) throw new BadExpression();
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
