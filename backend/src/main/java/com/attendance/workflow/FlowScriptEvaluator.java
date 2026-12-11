package com.attendance.workflow;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 脚本节点安全子集解释器 —— 宜搭脚本节点只支持 ES5；JDK 17 自带环境没有 JavaScript 引擎
 * （Nashorn 已移除，本项目也无 GraalJS 依赖），因此脚本节点用本解释器执行一个安全的 ES5 子集：
 *
 *   支持：var 声明、赋值、output.xxx = expr、input.xxx 读取、if/else、三元、return、
 *         数字/字符串/布尔/null、+ - * / %、== != === !== > >= < <=、&& || !、括号、
 *         Math.floor/ceil/round/max/min/abs、parseInt、parseFloat、String(x)、Number(x)。
 *   不支持：循环、函数定义、对象/数组字面量、new、网络请求、console/window 等全局对象、
 *         正则、异常处理。超出子集的写法会在设计器“测试运行”和运行时直接报错说明。
 *
 * 脚本示例：
 *   var h = input.hours;
 *   if (h > 8) { output.overtimeLevel = "long"; } else { output.overtimeLevel = "short"; }
 *   output.totalDays = Math.ceil(input.hours / 8);
 *
 * 解释器是纯计算、无 I/O、无循环，执行时间有界，不会卡住流程。
 */
public final class FlowScriptEvaluator {

    private FlowScriptEvaluator() {
    }

    /** 执行脚本，返回 output 对象写入的变量（键→值）。input 只读。 */
    public static Map<String, Object> eval(String script, Map<String, Object> input) {
        if (script == null || script.isBlank()) return Map.of();
        Parser p = new Parser(new Lexer(script).tokenize());
        List<Stmt> program = p.parseProgram();
        Env env = new Env(input == null ? Map.of() : input);
        for (Stmt s : program) {
            Object r = s.exec(env);
            if (r == ReturnSignal.INSTANCE) break;
        }
        return env.output;
    }

    /** 快速校验脚本是否在子集内（设计器“测试运行”前调）：返回 null 表示通过，否则返回错误信息。 */
    public static String validate(String script) {
        if (script == null || script.isBlank()) return "脚本为空";
        try {
            Parser p = new Parser(new Lexer(script).tokenize());
            p.parseProgram();
            return null;
        } catch (ScriptException e) {
            return e.getMessage();
        }
    }

    // ================= 词法 =================

    static final class ScriptException extends RuntimeException {
        ScriptException(String msg) {
            super(msg);
        }
    }

    enum TokKind {
        NUMBER, STRING, IDENT, OP, EOF
    }

    static final class Tok {
        final TokKind kind;
        final String text;

        Tok(TokKind kind, String text) {
            this.kind = kind;
            this.text = text;
        }

        public String toString() {
            return kind + "(" + text + ")";
        }
    }

    static final class Lexer {
        private final String src;
        private int i;

        Lexer(String src) {
            this.src = src;
        }

        List<Tok> tokenize() {
            List<Tok> out = new ArrayList<>();
            while (i < src.length()) {
                char c = src.charAt(i);
                if (Character.isWhitespace(c)) {
                    i++;
                    continue;
                }
                if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '/') {
                    while (i < src.length() && src.charAt(i) != '\n') i++;
                    continue;
                }
                if (c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '*') {
                    i += 2;
                    while (i + 1 < src.length() && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) i++;
                    i = Math.min(src.length(), i + 2);
                    continue;
                }
                if (c == '\'' || c == '"') {
                    int start = i++;
                    StringBuilder sb = new StringBuilder();
                    while (i < src.length() && src.charAt(i) != c) {
                        if (src.charAt(i) == '\\' && i + 1 < src.length()) {
                            char e = src.charAt(++i);
                            sb.append(switch (e) {
                                case 'n' -> "\n";
                                case 't' -> "\t";
                                case 'r' -> "\r";
                                default -> String.valueOf(e);
                            });
                            i++;
                        } else {
                            sb.append(src.charAt(i++));
                        }
                    }
                    if (i >= src.length()) throw new ScriptException("字符串未闭合（位置 " + start + "）");
                    i++;
                    out.add(new Tok(TokKind.STRING, sb.toString()));
                    continue;
                }
                if (Character.isDigit(c) || (c == '.' && i + 1 < src.length() && Character.isDigit(src.charAt(i + 1)))) {
                    int start = i;
                    while (i < src.length() && (Character.isDigit(src.charAt(i)) || src.charAt(i) == '.')) i++;
                    out.add(new Tok(TokKind.NUMBER, src.substring(start, i)));
                    continue;
                }
                if (Character.isJavaIdentifierStart(c) || c == '$' || c == '_') {
                    int start = i;
                    while (i < src.length() && (Character.isJavaIdentifierPart(src.charAt(i)) || src.charAt(i) == '$')) i++;
                    out.add(new Tok(TokKind.IDENT, src.substring(start, i)));
                    continue;
                }
                String three = i + 3 <= src.length() ? src.substring(i, i + 3) : "";
                String two = i + 2 <= src.length() ? src.substring(i, i + 2) : "";
                if ("===".equals(three) || "!==".equals(three)) {
                    out.add(new Tok(TokKind.OP, three));
                    i += 3;
                    continue;
                }
                if ("==".equals(two) || "!=".equals(two) || ">=".equals(two) || "<=".equals(two)
                        || "&&".equals(two) || "||".equals(two)) {
                    out.add(new Tok(TokKind.OP, two));
                    i += 2;
                    continue;
                }
                if ("+-*/%(){};.,?:=!<>".indexOf(c) >= 0) {
                    out.add(new Tok(TokKind.OP, String.valueOf(c)));
                    i++;
                    continue;
                }
                throw new ScriptException("不支持的字符 '" + c + "'（位置 " + i + "）");
            }
            out.add(new Tok(TokKind.EOF, ""));
            return out;
        }
    }

    // ================= 语法 =================

    interface Stmt {
        Object exec(Env env);
    }

    interface Expr {
        Object eval(Env env);
    }

    static final class ReturnSignal {
        static final ReturnSignal INSTANCE = new ReturnSignal();

        private ReturnSignal() {
        }
    }

    static final class ReturnStmt implements Stmt {
        final Expr expr;

        ReturnStmt(Expr expr) {
            this.expr = expr;
        }

        public Object exec(Env env) {
            if (expr != null) env.returnValue = expr.eval(env);
            return ReturnSignal.INSTANCE;
        }
    }

    static final class VarStmt implements Stmt {
        final String name;
        final Expr expr;

        VarStmt(String name, Expr expr) {
            this.name = name;
            this.expr = expr;
        }

        public Object exec(Env env) {
            env.vars.put(name, expr == null ? null : expr.eval(env));
            return null;
        }
    }

    static final class ExprStmt implements Stmt {
        final Expr expr;

        ExprStmt(Expr expr) {
            this.expr = expr;
        }

        public Object exec(Env env) {
            expr.eval(env);
            return null;
        }
    }

    static final class IfStmt implements Stmt {
        final Expr cond;
        final List<Stmt> thenBlock;
        final List<Stmt> elseBlock;

        IfStmt(Expr cond, List<Stmt> thenBlock, List<Stmt> elseBlock) {
            this.cond = cond;
            this.thenBlock = thenBlock;
            this.elseBlock = elseBlock;
        }

        public Object exec(Env env) {
            List<Stmt> block = truthy(cond.eval(env)) ? thenBlock : elseBlock;
            if (block == null) return null;
            for (Stmt s : block) {
                Object r = s.exec(env);
                if (r == ReturnSignal.INSTANCE) return r;
            }
            return null;
        }
    }

    static final class BlockStmt implements Stmt {
        final List<Stmt> stmts;

        BlockStmt(List<Stmt> stmts) {
            this.stmts = stmts;
        }

        public Object exec(Env env) {
            for (Stmt s : stmts) {
                Object r = s.exec(env);
                if (r == ReturnSignal.INSTANCE) return r;
            }
            return null;
        }
    }

    static final class Literal implements Expr {
        final Object value;

        Literal(Object value) {
            this.value = value;
        }

        public Object eval(Env env) {
            return value;
        }
    }

    static final class VarExpr implements Expr {
        final String name;

        VarExpr(String name) {
            this.name = name;
        }

        public Object eval(Env env) {
            if ("input".equals(name)) return env.input;
            if ("output".equals(name)) return env.output;
            if ("Math".equals(name)) return MathObj.INSTANCE;
            if (env.vars.containsKey(name)) return env.vars.get(name);
            throw new ScriptException("未定义的变量 '" + name + "'（请用 input.xxx 读取流程变量）");
        }
    }

    static final class MemberExpr implements Expr {
        final Expr obj;
        final String prop;

        MemberExpr(Expr obj, String prop) {
            this.obj = obj;
            this.prop = prop;
        }

        @SuppressWarnings("unchecked")
        public Object eval(Env env) {
            Object o = obj.eval(env);
            if (o instanceof Map) return ((Map<String, Object>) o).get(prop);
            if (o == MathObj.INSTANCE) return new MathFn(prop);
            throw new ScriptException("不能对非对象取值 ." + prop);
        }
    }

    static final class MathFn {
        final String name;

        MathFn(String name) {
            this.name = name;
        }
    }

    enum MathObj {
        INSTANCE
    }

    static final class AssignExpr implements Expr {
        final Expr target;
        final Expr value;

        AssignExpr(Expr target, Expr value) {
            this.target = target;
            this.value = value;
        }

        @SuppressWarnings("unchecked")
        public Object eval(Env env) {
            Object v = value.eval(env);
            if (target instanceof VarExpr ve) {
                if ("input".equals(ve.name) || "output".equals(ve.name) || "Math".equals(ve.name)) {
                    throw new ScriptException("不能给 '" + ve.name + "' 整体赋值");
                }
                env.vars.put(ve.name, v);
                return v;
            }
            if (target instanceof MemberExpr me) {
                Object o = me.obj.eval(env);
                if (o == env.output) {
                    env.output.put(me.prop, v);
                    return v;
                }
                if (o == env.input) throw new ScriptException("input 是只读的，不能赋值");
                if (o instanceof Map) {
                    ((Map<String, Object>) o).put(me.prop, v);
                    return v;
                }
                throw new ScriptException("不能对该对象赋值 ." + me.prop);
            }
            throw new ScriptException("赋值目标非法");
        }
    }

    static final class CallExpr implements Expr {
        final Expr fn;
        final List<Expr> args;

        CallExpr(Expr fn, List<Expr> args) {
            this.fn = fn;
            this.args = args;
        }

        public Object eval(Env env) {
            Object f = fn.eval(env);
            List<Object> a = new ArrayList<>();
            for (Expr e : args) a.add(e.eval(env));
            if (f instanceof MathFn mf) return callMath(mf.name, a);
            if (fn instanceof VarExpr ve) {
                return switch (ve.name) {
                    case "parseInt" -> (double) (long) toNumber(a.isEmpty() ? null : a.get(0));
                    case "parseFloat" -> toNumber(a.isEmpty() ? null : a.get(0));
                    case "String" -> a.isEmpty() ? "" : FlowScriptEvaluator.toString(a.get(0));
                    case "Number" -> toNumber(a.isEmpty() ? null : a.get(0));
                    default -> throw new ScriptException("不支持的函数 '" + ve.name + "'");
                };
            }
            throw new ScriptException("不支持的函数调用");
        }

        private Object callMath(String name, List<Object> a) {
            if (a.isEmpty()) throw new ScriptException("Math." + name + " 缺少参数");
            double x = toNumber(a.get(0));
            return switch (name) {
                case "floor" -> (double) (long) Math.floor(x);
                case "ceil" -> (double) (long) Math.ceil(x);
                case "round" -> (double) Math.round(x);
                case "abs" -> Math.abs(x);
                case "max" -> {
                    double m = x;
                    for (int i = 1; i < a.size(); i++) m = Math.max(m, toNumber(a.get(i)));
                    yield m;
                }
                case "min" -> {
                    double m = x;
                    for (int i = 1; i < a.size(); i++) m = Math.min(m, toNumber(a.get(i)));
                    yield m;
                }
                default -> throw new ScriptException("不支持的 Math 方法 '" + name + "'");
            };
        }
    }

    static final class UnaryExpr implements Expr {
        final String op;
        final Expr expr;

        UnaryExpr(String op, Expr expr) {
            this.op = op;
            this.expr = expr;
        }

        public Object eval(Env env) {
            return switch (op) {
                case "!" -> !truthy(expr.eval(env));
                case "-" -> -toNumber(expr.eval(env));
                case "+" -> toNumber(expr.eval(env));
                default -> throw new ScriptException("不支持的一元运算符 '" + op + "'");
            };
        }
    }

    static final class BinaryExpr implements Expr {
        final String op;
        final Expr left;
        final Expr right;

        BinaryExpr(String op, Expr left, Expr right) {
            this.op = op;
            this.left = left;
            this.right = right;
        }

        public Object eval(Env env) {
            if ("&&".equals(op)) {
                Object l = left.eval(env);
                return truthy(l) ? right.eval(env) : l;
            }
            if ("||".equals(op)) {
                Object l = left.eval(env);
                return truthy(l) ? l : right.eval(env);
            }
            Object l = left.eval(env);
            Object r = right.eval(env);
            return switch (op) {
                case "+" -> (l instanceof String || r instanceof String)
                        ? FlowScriptEvaluator.toString(l) + FlowScriptEvaluator.toString(r) : toNumber(l) + toNumber(r);
                case "-" -> toNumber(l) - toNumber(r);
                case "*" -> toNumber(l) * toNumber(r);
                case "/" -> {
                    double d = toNumber(r);
                    if (d == 0) throw new ScriptException("除数不能为 0");
                    yield toNumber(l) / d;
                }
                case "%" -> toNumber(l) % toNumber(r);
                case "==" -> looseEq(l, r);
                case "!=" -> !looseEq(l, r);
                case "===" -> strictEq(l, r);
                case "!==" -> !strictEq(l, r);
                case ">" -> compare(l, r) > 0;
                case ">=" -> compare(l, r) >= 0;
                case "<" -> compare(l, r) < 0;
                case "<=" -> compare(l, r) <= 0;
                default -> throw new ScriptException("不支持的运算符 '" + op + "'");
            };
        }
    }

    static final class TernaryExpr implements Expr {
        final Expr cond;
        final Expr thenE;
        final Expr elseE;

        TernaryExpr(Expr cond, Expr thenE, Expr elseE) {
            this.cond = cond;
            this.thenE = thenE;
            this.elseE = elseE;
        }

        public Object eval(Env env) {
            return truthy(cond.eval(env)) ? thenE.eval(env) : elseE.eval(env);
        }
    }

    static final class Env {
        final Map<String, Object> input;
        final Map<String, Object> output = new LinkedHashMap<>();
        final Map<String, Object> vars = new LinkedHashMap<>();
        Object returnValue;

        Env(Map<String, Object> input) {
            this.input = input;
        }
    }

    static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.doubleValue() != 0;
        if (v instanceof String s) return !s.isEmpty();
        return true;
    }

    static double toNumber(Object v) {
        if (v == null) return 0;
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof Boolean b) return b ? 1 : 0;
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            throw new ScriptException("无法把 '" + v + "' 转成数字");
        }
    }

    static String toString(Object v) {
        if (v == null) return "";
        if (v instanceof Double d) {
            if (d == Math.floor(d) && !Double.isInfinite(d)) return String.valueOf(d.longValue());
            return String.valueOf(d);
        }
        return String.valueOf(v);
    }

    static boolean looseEq(Object l, Object r) {
        if (l == null || r == null) return l == r;
        if (l instanceof Number || r instanceof Number) {
            try {
                return toNumber(l) == toNumber(r);
            } catch (ScriptException e) {
                return false;
            }
        }
        return toString(l).equals(toString(r));
    }

    static boolean strictEq(Object l, Object r) {
        if (l == null || r == null) return l == r;
        if (l.getClass() != r.getClass()) {
            if (l instanceof Number && r instanceof Number) return ((Number) l).doubleValue() == ((Number) r).doubleValue();
            return false;
        }
        return l.equals(r);
    }

    static int compare(Object l, Object r) {
        if (l instanceof Number || r instanceof Number) {
            return Double.compare(toNumber(l), toNumber(r));
        }
        return toString(l).compareTo(toString(r));
    }

    // ================= 解析 =================

    static final class Parser {
        private final List<Tok> toks;
        private int pos;

        Parser(List<Tok> toks) {
            this.toks = toks;
        }

        List<Stmt> parseProgram() {
            List<Stmt> out = new ArrayList<>();
            while (!isEof()) {
                skipSemi();
                if (isEof()) break;
                out.add(parseStatement());
            }
            return out;
        }

        private List<Stmt> parseBlock() {
            expect("{");
            List<Stmt> out = new ArrayList<>();
            while (!peekOp("}")) {
                if (isEof()) throw new ScriptException("代码块缺少 '}'");
                skipSemi();
                if (peekOp("}")) break;
                out.add(parseStatement());
            }
            expect("}");
            return out;
        }

        private Stmt parseStatement() {
            if (peekIdent("var")) {
                next();
                Tok name = next();
                if (name.kind != TokKind.IDENT) throw new ScriptException("var 后面应为变量名");
                Expr init = null;
                if (peekOp("=")) {
                    next();
                    init = parseExpr();
                }
                optSemi();
                return new VarStmt(name.text, init);
            }
            if (peekIdent("if")) {
                next();
                expect("(");
                Expr cond = parseExpr();
                expect(")");
                List<Stmt> thenB = parseBlockOrSingle();
                List<Stmt> elseB = null;
                if (peekIdent("else")) {
                    next();
                    elseB = parseBlockOrSingle();
                }
                return new IfStmt(cond, thenB, elseB);
            }
            if (peekIdent("return")) {
                next();
                if (peekOp(";") || peekOp("}") || isEof()) {
                    optSemi();
                    return new ReturnStmt(null);
                }
                Expr e = parseExpr();
                optSemi();
                return new ReturnStmt(e);
            }
            if (peekOp("{")) {
                return new BlockStmt(parseBlock());
            }
            Expr e = parseExpr();
            optSemi();
            return new ExprStmt(e);
        }

        private List<Stmt> parseBlockOrSingle() {
            if (peekOp("{")) return parseBlock();
            return List.of(parseStatement());
        }

        private Expr parseExpr() {
            return parseAssign();
        }

        private Expr parseAssign() {
            Expr left = parseTernary();
            if (peekOp("=")) {
                next();
                Expr right = parseAssign();
                return new AssignExpr(left, right);
            }
            return left;
        }

        private Expr parseTernary() {
            Expr cond = parseOr();
            if (peekOp("?")) {
                next();
                Expr thenE = parseExpr();
                expect(":");
                Expr elseE = parseTernary();
                return new TernaryExpr(cond, thenE, elseE);
            }
            return cond;
        }

        private Expr parseOr() {
            Expr e = parseAnd();
            while (peekOp("||")) {
                next();
                e = new BinaryExpr("||", e, parseAnd());
            }
            return e;
        }

        private Expr parseAnd() {
            Expr e = parseEquality();
            while (peekOp("&&")) {
                next();
                e = new BinaryExpr("&&", e, parseEquality());
            }
            return e;
        }

        private Expr parseEquality() {
            Expr e = parseRelational();
            while (true) {
                if (peekOp("==") || peekOp("!=") || peekOp("===") || peekOp("!==")) {
                    String op = next().text;
                    e = new BinaryExpr(op, e, parseRelational());
                } else break;
            }
            return e;
        }

        private Expr parseRelational() {
            Expr e = parseAdditive();
            while (peekOp(">") || peekOp(">=") || peekOp("<") || peekOp("<=")) {
                String op = next().text;
                e = new BinaryExpr(op, e, parseAdditive());
            }
            return e;
        }

        private Expr parseAdditive() {
            Expr e = parseMultiplicative();
            while (peekOp("+") || peekOp("-")) {
                String op = next().text;
                e = new BinaryExpr(op, e, parseMultiplicative());
            }
            return e;
        }

        private Expr parseMultiplicative() {
            Expr e = parseUnary();
            while (peekOp("*") || peekOp("/") || peekOp("%")) {
                String op = next().text;
                e = new BinaryExpr(op, e, parseUnary());
            }
            return e;
        }

        private Expr parseUnary() {
            if (peekOp("!") || peekOp("-") || peekOp("+")) {
                String op = next().text;
                return new UnaryExpr(op, parseUnary());
            }
            return parsePostfix();
        }

        private Expr parsePostfix() {
            Expr e = parsePrimary();
            while (true) {
                if (peekOp(".")) {
                    next();
                    Tok name = next();
                    if (name.kind != TokKind.IDENT) throw new ScriptException("'.' 后面应为属性名");
                    e = new MemberExpr(e, name.text);
                } else if (peekOp("(")) {
                    next();
                    List<Expr> args = new ArrayList<>();
                    if (!peekOp(")")) {
                        args.add(parseExpr());
                        while (peekOp(",")) {
                            next();
                            args.add(parseExpr());
                        }
                    }
                    expect(")");
                    e = new CallExpr(e, args);
                } else break;
            }
            return e;
        }

        private Expr parsePrimary() {
            Tok t = next();
            return switch (t.kind) {
                case NUMBER -> new Literal(Double.parseDouble(t.text));
                case STRING -> new Literal(t.text);
                case IDENT -> switch (t.text) {
                    case "true" -> new Literal(Boolean.TRUE);
                    case "false" -> new Literal(Boolean.FALSE);
                    case "null" -> new Literal(null);
                    case "undefined" -> new Literal(null);
                    default -> new VarExpr(t.text);
                };
                case OP -> {
                    if ("(".equals(t.text)) {
                        Expr e = parseExpr();
                        expect(")");
                        yield e;
                    }
                    throw new ScriptException("意外的符号 '" + t.text + "'");
                }
                case EOF -> throw new ScriptException("表达式不完整");
            };
        }

        private boolean isEof() {
            return toks.get(pos).kind == TokKind.EOF;
        }

        private Tok peek() {
            return toks.get(pos);
        }

        private boolean peekOp(String op) {
            Tok t = peek();
            return t.kind == TokKind.OP && op.equals(t.text);
        }

        private boolean peekIdent(String name) {
            Tok t = peek();
            return t.kind == TokKind.IDENT && name.equals(t.text);
        }

        private Tok next() {
            return toks.get(pos++);
        }

        private void expect(String op) {
            if (!peekOp(op)) throw new ScriptException("需要 '" + op + "'，实际为 '" + peek().text + "'");
            next();
        }

        private void optSemi() {
            if (peekOp(";")) next();
        }

        private void skipSemi() {
            while (peekOp(";")) next();
        }
    }
}
