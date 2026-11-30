// A small expression language for automation: the value of a parameter as a function of the position in beats.
//   variables: t (beats since the start), bar (t / 4), beat (fractional part of t), pi
//   operators: + - * / % ^ and parentheses; numbers like 0.5 or 2e-3
//   functions of one value: sin cos tan abs sqrt exp log floor ceil frac round sign ease (smoothstep of 0..1) saw01 (frac)
//   waves, taking a phase in CYCLES and giving -1..1: tri saw sqr rand (a new random value on every whole cycle) noise (smooth random)
//   two or three values: min max pow mod pulse(phase, width) step(edge, x) clamp(x, lo, hi) mix(a, b, k)
// The result is kept inside 0..1 (a value that is not a number counts as 0).
#pragma once
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

namespace zdsp {

class Formula {
public:
    /** Compiles [src]; on failure returns null and puts a short message in [err]. */
    static std::shared_ptr<const Formula> compile(const std::string& src, std::string* err);
    /** The value at [t] beats, in 0..1. */
    float eval(double t) const { const double v = node(root_, t); return std::isfinite(v) ? (float)std::fmin(1.0, std::fmax(0.0, v)) : 0.f; }
    /** The raw value (not clamped), for tests. */
    double raw(double t) const { return node(root_, t); }

    enum Op { Num, VarT, VarBar, VarBeat, Neg, Add, Sub, Mul, Div, Mod, Pow, F1, F2, F3 };
    struct Node { Op op = Num; int a = -1, b = -1, c = -1; double v = 0; int fn = 0; };

private:
    std::vector<Node> n_; int root_ = 0;
    struct Parser;
    friend struct Parser;

    static double hash01(int64_t k) { uint64_t h = (uint64_t)k * 0x9E3779B97F4A7C15ull; h ^= h >> 29; h *= 0xBF58476D1CE4E5B9ull; h ^= h >> 32; return (double)(h & 0xFFFFFF) / 16777215.0; }
    static double frac(double x) { return x - std::floor(x); }
    static double f1(int fn, double x) {
        switch (fn) {
            case 0: return std::sin(x); case 1: return std::cos(x); case 2: return std::tan(x); case 3: return std::fabs(x); case 4: return std::sqrt(x); case 5: return std::exp(x); case 6: return std::log(x);
            case 7: return std::floor(x); case 8: return std::ceil(x); case 9: return frac(x); case 10: return std::round(x); case 11: return x > 0 ? 1.0 : x < 0 ? -1.0 : 0.0;
            case 12: { const double u = std::fmin(1.0, std::fmax(0.0, x)); return u * u * (3 - 2 * u); }
            case 13: { const double p = frac(x); return p < 0.25 ? 4 * p : p < 0.75 ? 2 - 4 * p : 4 * p - 4; }   // tri
            case 14: return 2 * frac(x) - 1;                                                                      // saw
            case 15: return frac(x) < 0.5 ? 1.0 : -1.0;                                                           // sqr
            case 16: return 2 * hash01((int64_t)std::floor(x)) - 1;                                               // rand
            case 17: { const int64_t i = (int64_t)std::floor(x); const double u = frac(x), s = u * u * (3 - 2 * u); return 2 * ((1 - s) * hash01(i) + s * hash01(i + 1)) - 1; }   // noise
            default: return 0;
        }
    }
    static double f2(int fn, double a, double b) {
        switch (fn) { case 0: return std::fmin(a, b); case 1: return std::fmax(a, b); case 2: return std::pow(a, b); case 3: return b == 0 ? 0 : a - b * std::floor(a / b); case 4: return frac(a) < b ? 1.0 : -1.0; case 5: return b >= a ? 1.0 : 0.0; default: return 0; }
    }
    static double f3(int fn, double a, double b, double c) { return fn == 0 ? std::fmin(std::fmax(a, b), c) : a + (b - a) * c; }   // clamp(x, lo, hi), mix(a, b, k)
    double node(int i, double t) const {
        const Node& x = n_[(size_t)i];
        switch (x.op) {
            case Num: return x.v; case VarT: return t; case VarBar: return t / 4.0; case VarBeat: return frac(t);
            case Neg: return -node(x.a, t); case Add: return node(x.a, t) + node(x.b, t); case Sub: return node(x.a, t) - node(x.b, t); case Mul: return node(x.a, t) * node(x.b, t);
            case Div: { const double d = node(x.b, t); return d == 0 ? 0 : node(x.a, t) / d; }
            case Mod: { const double d = node(x.b, t), a = node(x.a, t); return d == 0 ? 0 : a - d * std::floor(a / d); }
            case Pow: return std::pow(node(x.a, t), node(x.b, t));
            case F1: return f1(x.fn, node(x.a, t)); case F2: return f2(x.fn, node(x.a, t), node(x.b, t)); case F3: return f3(x.fn, node(x.a, t), node(x.b, t), node(x.c, t));
        }
        return 0;
    }
};

struct Formula::Parser {
    const std::string& s; size_t pos; Formula& f; std::string err; int depth;
    int add(Node n) { if (f.n_.size() >= 200) { if (err.empty()) err = "too many terms"; return 0; } f.n_.push_back(n); return (int)f.n_.size() - 1; }
    void skip() { while (pos < s.size() && (s[pos] == ' ' || s[pos] == '\t' || s[pos] == '\n')) pos++; }
    bool eat(char c) { skip(); if (pos < s.size() && s[pos] == c) { pos++; return true; } return false; }
    int fail(const std::string& m) { if (err.empty()) err = m; return 0; }
    int expr() {
        if (++depth > 40) return fail("too deeply nested");
        int l = term();
        while (err.empty()) { skip(); if (pos >= s.size()) break; const char c = s[pos]; if (c != '+' && c != '-') break; pos++; const int r = term(); Node n; n.op = c == '+' ? Add : Sub; n.a = l; n.b = r; l = add(n); }
        depth--; return l;
    }
    int term() {
        int l = unary();
        while (err.empty()) { skip(); if (pos >= s.size()) break; const char c = s[pos]; if (c != '*' && c != '/' && c != '%') break; pos++; const int r = unary(); Node n; n.op = c == '*' ? Mul : c == '/' ? Div : Mod; n.a = l; n.b = r; l = add(n); }
        return l;
    }
    int unary() {
        if (eat('-')) { if (++depth > 40) return fail("too deeply nested"); const int a = unary(); depth--; Node n; n.op = Neg; n.a = a; return add(n); }
        if (eat('+')) return unary();
        const int base = primary();
        if (eat('^')) { if (++depth > 40) return fail("too deeply nested"); const int e = unary(); depth--; Node n; n.op = Pow; n.a = base; n.b = e; return add(n); }
        return base;
    }
    int primary() {
        skip(); if (pos >= s.size()) return fail("the expression ends too early");
        const char c = s[pos];
        if (c == '(') { pos++; const int e = expr(); if (!eat(')')) return fail("missing ')' at " + std::to_string(pos + 1)); return e; }
        if ((c >= '0' && c <= '9') || c == '.') { char* end = nullptr; const double v = std::strtod(s.c_str() + pos, &end); if (end == s.c_str() + pos) return fail("bad number at " + std::to_string(pos + 1)); pos = (size_t)(end - s.c_str()); Node n; n.v = v; return add(n); }
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_') {
            size_t e = pos; while (e < s.size() && ((s[e] >= 'a' && s[e] <= 'z') || (s[e] >= 'A' && s[e] <= 'Z') || (s[e] >= '0' && s[e] <= '9') || s[e] == '_')) e++;
            std::string id = s.substr(pos, e - pos); for (auto& ch : id) if (ch >= 'A' && ch <= 'Z') ch = (char)(ch - 'A' + 'a'); pos = e; skip();
            if (pos < s.size() && s[pos] == '(') {
                pos++; std::vector<int> args;
                if (!eat(')')) { while (true) { args.push_back(expr()); if (!err.empty()) return 0; if (eat(',')) continue; if (eat(')')) break; return fail("missing ')' at " + std::to_string(pos + 1)); } }
                static const char* one[] = {"sin", "cos", "tan", "abs", "sqrt", "exp", "log", "floor", "ceil", "frac", "round", "sign", "ease", "tri", "saw", "sqr", "rand", "noise"};
                static const char* two[] = {"min", "max", "pow", "mod", "pulse", "step"}; static const char* three[] = {"clamp", "mix"};
                Node n;
                for (int i = 0; i < 18; i++) if (id == one[i]) { if (args.size() != 1) return fail(id + " takes 1 value"); n.op = F1; n.fn = i; n.a = args[0]; return add(n); }
                if (id == "saw01") { if (args.size() != 1) return fail("saw01 takes 1 value"); n.op = F1; n.fn = 9; n.a = args[0]; return add(n); }
                for (int i = 0; i < 6; i++) if (id == two[i]) { if (args.size() != 2) return fail(id + " takes 2 values"); n.op = F2; n.fn = i; n.a = args[0]; n.b = args[1]; return add(n); }
                for (int i = 0; i < 2; i++) if (id == three[i]) { if (args.size() != 3) return fail(id + " takes 3 values"); n.op = F3; n.fn = i; n.a = args[0]; n.b = args[1]; n.c = args[2]; return add(n); }
                return fail("unknown function '" + id + "'");
            }
            Node n;
            if (id == "t") n.op = VarT; else if (id == "bar") n.op = VarBar; else if (id == "beat") n.op = VarBeat; else if (id == "pi") { n.op = Num; n.v = 3.14159265358979323846; } else if (id == "e") { n.op = Num; n.v = 2.71828182845904523536; }
            else return fail("unknown name '" + id + "'");
            return add(n);
        }
        return fail(std::string("unexpected '") + c + "' at " + std::to_string(pos + 1));
    }
};

inline std::shared_ptr<const Formula> Formula::compile(const std::string& src, std::string* err) {
    auto f = std::make_shared<Formula>(); Parser p{src, 0, *f, "", 0};
    if (src.size() > 400) { if (err) *err = "too long (400 characters at most)"; return nullptr; }
    const int root = p.expr();
    if (p.err.empty()) { p.skip(); if (p.pos < src.size()) p.err = std::string("unexpected '") + src[p.pos] + "' at " + std::to_string(p.pos + 1); }
    if (!p.err.empty()) { if (err) *err = p.err; return nullptr; }
    f->root_ = root; return f;
    }

}  // namespace zdsp
