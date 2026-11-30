#include "../dsp/formula.h"
#include <cstdio>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("formula: %-72s %s (%.4f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
static double val(const char* src, double t) { std::string e; auto f = Formula::compile(src, &e); if (!f) { printf("  compile error for '%s': %s\n", src, e.c_str()); return -999; } return f->raw(t); }
static bool bad(const char* src) { std::string e; return !Formula::compile(src, &e) && !e.empty(); }
int main() {
    check("numbers and precedence: 1 + 2 * 3 = 7", std::fabs(val("1 + 2 * 3", 0) - 7) < 1e-12, val("1 + 2 * 3", 0));
    check("parentheses and unary minus: -(1 + 2) * 2 = -6", std::fabs(val("-(1 + 2) * 2", 0) + 6) < 1e-12, val("-(1 + 2) * 2", 0));
    check("power is right-associative and binds tighter than minus: 2 ^ 3 ^ 2 = 512, -2 ^ 2 = -4", std::fabs(val("2 ^ 3 ^ 2", 0) - 512) < 1e-9 && std::fabs(val("-2 ^ 2", 0) + 4) < 1e-9, val("-2 ^ 2", 0));
    check("modulo of negatives follows the floor: -1 % 4 = 3", std::fabs(val("-1 % 4", 0) - 3) < 1e-12, val("-1 % 4", 0));
    check("variables: t, bar, beat", std::fabs(val("t", 6) - 6) < 1e-12 && std::fabs(val("bar", 6) - 1.5) < 1e-12 && std::fabs(val("beat", 6.25) - 0.25) < 1e-12, val("beat", 6.25));
    check("sin(2 * pi * t / 4): a quarter at t = 1 is 1, at t = 3 is -1", std::fabs(val("sin(2*pi*t/4)", 1) - 1) < 1e-9 && std::fabs(val("sin(2*pi*t/4)", 3) + 1) < 1e-9, val("sin(2*pi*t/4)", 3));
    check("tri / saw / sqr over cycles: 0, 1, 0, -1", std::fabs(val("tri(t)", 0.25) - 1) < 1e-12 && std::fabs(val("tri(t)", 0.75) + 1) < 1e-12 && std::fabs(val("saw(t)", 0.5)) < 1e-12 && val("sqr(t)", 0.25) == 1 && val("sqr(t)", 0.75) == -1, val("saw(t)", 0.5));
    check("rand holds one value per cycle, in -1..1, and changes between cycles", val("rand(t)", 3.1) == val("rand(t)", 3.9) && val("rand(t)", 3.5) != val("rand(t)", 4.5) && std::fabs(val("rand(t)", 7.2)) <= 1, val("rand(t)", 3.5));
    check("noise is continuous (neighbouring samples are close) and in -1..1", std::fabs(val("noise(t)", 2.0) - val("noise(t)", 2.001)) < 0.05 && std::fabs(val("noise(t)", 5.3)) <= 1, val("noise(t)", 2.0));
    check("min / max / clamp / mix / step / pulse", val("min(2, 3)", 0) == 2 && val("max(2, 3)", 0) == 3 && val("clamp(5, 0, 1)", 0) == 1 && std::fabs(val("mix(2, 4, 0.25)", 0) - 2.5) < 1e-12 && val("step(1, 2)", 0) == 1 && val("step(1, 0.5)", 0) == 0 && val("pulse(t, 0.25)", 0.1) == 1 && val("pulse(t, 0.25)", 0.5) == -1, 0);
    check("ease is a smoothstep: ease(0.5) = 0.5, ease(0) = 0, ease(2) = 1", std::fabs(val("ease(0.5)", 0) - 0.5) < 1e-12 && val("ease(0)", 0) == 0 && val("ease(2)", 0) == 1, 0);
    check("the result is clamped to 0..1 and a division by zero or a NaN gives 0", [&] { auto f = Formula::compile("2 * t", nullptr); auto g = Formula::compile("1 / (t - 1)", nullptr); auto h = Formula::compile("sqrt(0 - 1)", nullptr); return f && g && h && f->eval(5) == 1.f && f->eval(-5) == 0.f && g->eval(1) == 0.f && h->eval(0) == 0.f; }(), 0);
    check("a typical formula: 0.5 + 0.4 * sin(2 * pi * t / 8) stays between 0.1 and 0.9", [&] { auto f = Formula::compile("0.5 + 0.4 * sin(2 * pi * t / 8)", nullptr); float lo = 2, hi = -1; for (int i = 0; i < 1600; i++) { const float v = f->eval(i * 0.01); lo = std::fmin(lo, v); hi = std::fmax(hi, v); } return std::fabs(lo - 0.1f) < 0.005f && std::fabs(hi - 0.9f) < 0.005f; }(), 0);
    check("names are not case sensitive", val("SIN(PI / 2) + T", 1) > 1.99, val("SIN(PI / 2) + T", 1));
    check("mistakes are reported, never crash: 1 +, (1, foo(1), sin(1, 2), 1 2, @", bad("1 +") && bad("(1") && bad("foo(1)") && bad("sin(1, 2)") && bad("1 2") && bad("@") && bad("") && bad("x"), 0);
    { std::string deep(100, '('); deep += "1"; deep += std::string(100, ')'); check("100 nested parentheses are refused (not a stack overflow)", bad(deep.c_str()), 0);
      std::string longx = "1"; for (int i = 0; i < 300; i++) longx += "+1"; check("a very long expression is refused", bad(longx.c_str()), 0);
      std::string minus(80, '-'); minus += "1"; check("80 unary minuses are refused", bad(minus.c_str()), 0); }
    check("error messages say where", [] { std::string e; Formula::compile("1 + $", &e); return e.find("5") != std::string::npos; }(), 0);
    return fails ? 1 : 0;
}
