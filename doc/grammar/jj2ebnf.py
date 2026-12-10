#!/usr/bin/env python3
"""Extract a readable EBNF grammar from PRISM's JavaCC grammar (PrismParser.jj).

Unlike JJDoc, it reads the .jj source, so it can see the
parser's boolean parameters (prop, pathprop) and the Java blocks that use them:

- Productions are specialised per context: each (prop, pathprop) combination
  reached from the start symbols becomes its own nonterminal (expr, prop, path).
  Alternatives guarded by `{ if (!prop) throw ... }` are dropped where the guard fails.
- Alternatives that unconditionally throw (error-reporting branches) are dropped.
- Alternatives using legacy tokens are dropped (listed separately).
- Identical instances are merged, trivial wrappers inlined, tokens shown as literals.
- Chains of precedence-climbing productions are folded into one rule per context,
  with a generated precedence table.

The output is a check, not documentation: the manual's grammar
(in doc/manual/Reference/PRISMLanguageSyntax.md) is written by hand, and a change in
the output (doc/grammar/generated.md, kept up to date by doc/update-generated.py)
means that the page needs reviewing.

Usage: jj2ebnf.py PrismParser.jj > generated.md
"""

import re
import sys
from collections import OrderedDict

# ---------------------------------------------------------------------------
# Configuration (the only PRISM-specific knowledge in this script)

ROOTS = [("ModulesFile", ()), ("PropertiesFile", ())]

# Tokens that only appear in legacy syntax: alternatives using them are dropped
LEGACY_TOKENS = {"PROBABILISTIC", "NONDETERMINISTIC", "STOCHASTIC", "RATE", "PROB", "FUNC"}

# Names for the lexical classes
REG_NAMES = {"REG_IDENT": "ident", "REG_IDENTPRIME": "ident'", "REG_INT": "int",
             "REG_DOUBLE": "double", "EOF": None}

# Names of contexts, by the values of the boolean parameters (prop, pathprop)
CONTEXTS = {(): "", (False, False): "", (True, False): "prop", (True, True): "path"}

# Names for specific productions (per context, or for all); default is kebab-case
RENAME = {
    "ExpressionITE": {(False, False): "expr", (True, False): "prop"},
    "ExpressionTemporalBinary": {(True, True): "path"},
    "ExpressionBasic": {(False, False): "atom", (True, False): "prop-atom", (True, True): "path-atom"},
    "ModulesFile": "model", "PropertiesFile": "properties-file",
    "ModulesFileType": "model-type", "SystemEndsystem": "system",
    "Declaration": "var-decl", "DeclarationVarType": "var-type",
    "RewardStruct": "rewards", "ObservableVars": "observables",
    "ExpressionFuncArgs": "args", "ExpressionProb": "p-operator", "ExpressionSS": "s-operator",
    "ExpressionReward": "r-operator", "ExpressionExists": "e-operator", "ExpressionForAll": "a-operator",
    "ExpressionStrategy": "strategy-operator", "ExpressionFilter": "filter-function",
    "Filter": "old-filter", "ExpressionFuncOrIdent": "ident-or-call", "ExpressionFuncMinMax": "min-max-call",
    "ExpressionRewardContents": "reward-path", "ExpressionTemporalUnary": {(True, True): "path-unary"},
    "ExpressionParenth": "parenth", "SystemDefn": "sys", "SystemInterleaved": "sys",
}

# Lexical restrictions hidden in Java code: replace a nonterminal inside one production
OVERRIDES = {
    # ExpressionTemporalOptions checks the identifier is "discount"
    ("ExpressionTemporalOptions", "Identifier"): ("lit", "discount"),
}

# ---------------------------------------------------------------------------
# AST: ("seq", [items]), ("alt", [items]), ("opt", x), ("star", x), ("plus", x),
#      ("tok", NAME), ("lit", text), ("nt", name, args), ("java", text)

EPS = ("seq", [])
VOID = ("alt", [])


def strip_comments(text):
    out, i, n = [], 0, len(text)
    while i < n:
        c = text[i]
        if c in "\"'":
            j = i + 1
            while j < n and text[j] != c:
                j += 2 if text[j] == "\\" else 1
            out.append(text[i:j + 1]); i = j + 1
        elif text.startswith("//", i):
            j = text.find("\n", i); i = n if j < 0 else j
        elif text.startswith("/*", i):
            j = text.find("*/", i); i = n if j < 0 else j + 2
        else:
            out.append(c); i += 1
    return "".join(out)


def balanced(text, i, open_, close):
    """text[i] == open_; return index just after the matching close."""
    depth, n = 0, len(text)
    while i < n:
        c = text[i]
        if c in "\"'":
            j = i + 1
            while j < n and text[j] != c:
                j += 2 if text[j] == "\\" else 1
            i = j + 1; continue
        if c == open_: depth += 1
        elif c == close:
            depth -= 1
            if depth == 0: return i + 1
        i += 1
    raise ValueError("unbalanced")


def parse_tokens(text):
    lits = {}
    for m in re.finditer(r"(?:SPECIAL_)?TOKEN\s*:\s*\{", text):
        end = balanced(text, m.end() - 1, "{", "}")
        for t in re.finditer(r"<\s*(\w+)\s*:\s*\"((?:[^\"\\]|\\.)*)\"\s*>", text[m.end():end]):
            lits[t.group(1)] = t.group(2).encode().decode("unicode_escape")
    return lits


def lex_expansion(s):
    toks, i, n = [], 0, len(s)
    while i < n:
        c = s[i]
        if c.isspace(): i += 1; continue
        if c == "{":
            j = balanced(s, i, "{", "}"); toks.append(("java", s[i + 1:j - 1])); i = j; continue
        if c == "<":
            j = s.index(">", i); toks.append(("tok", s[i + 1:j].strip())); i = j + 1; continue
        if c == '"':
            j = i + 1
            while s[j] != '"': j += 2 if s[j] == "\\" else 1
            toks.append(("lit", s[i + 1:j])); i = j + 1; continue
        m = re.match(r"[A-Za-z_][\w.]*", s[i:])
        if m:
            word, j = m.group(0), i + m.end()
            k = j
            while k < n and s[k].isspace(): k += 1
            if word == "LOOKAHEAD":
                i = balanced(s, k, "(", ")"); continue
            if k < n and s[k] == "=" and not s.startswith("==", k):
                i = k + 1; continue                      # "var =" assignment
            if k < n and s[k] == "(":
                e = balanced(s, k, "(", ")")
                args = [a.strip() for a in split_args(s[k + 1:e - 1])]
                toks.append(("nt", word.split(".")[-1], tuple(args))); i = e; continue
            raise ValueError("unexpected word %r in expansion" % word)
        if c in "()[]|*+?":
            toks.append(("p", c)); i += 1; continue
        raise ValueError("unexpected %r in expansion: %r" % (c, s[i:i + 40]))
    return toks


def split_args(s):
    args, depth, cur = [], 0, ""
    for c in s:
        if c == "," and depth == 0: args.append(cur); cur = ""; continue
        depth += c in "(["; depth -= c in ")]"; cur += c
    return args + [cur] if cur.strip() else args


class ExpParser:
    def __init__(self, toks): self.t, self.i = toks, 0
    def peek(self): return self.t[self.i] if self.i < len(self.t) else None
    def choice(self):
        alts = [self.seq()]
        while self.peek() == ("p", "|"):
            self.i += 1; alts.append(self.seq())
        return alts[0] if len(alts) == 1 else ("alt", alts)
    def seq(self):
        items = []
        while self.peek() is not None and self.peek() not in (("p", "|"), ("p", ")"), ("p", "]")):
            items.append(self.item())
        return ("seq", items)
    def item(self):
        t = self.peek(); self.i += 1
        if t == ("p", "("):
            x = self.choice(); assert self.peek() == ("p", ")"); self.i += 1
        elif t == ("p", "["):
            x = self.choice(); assert self.peek() == ("p", "]"); self.i += 1
            return ("opt", x)
        else:
            x = t
        q = self.peek()
        if q in (("p", "*"), ("p", "+"), ("p", "?")):
            self.i += 1
            return ({"*": "star", "+": "plus", "?": "opt"}[q[1]], x)
        return x


def parse_productions(text):
    body = strip_comments(text[text.index("PARSER_END"):])
    prods = OrderedDict()
    hdr = re.compile(r"^[\w.<>\[\]]+\s+(\w+)\s*\(([^)]*)\)\s*(?:throws\s+[\w\s,]+)?:\s*\{", re.M)
    pos = 0
    while True:
        m = hdr.search(body, pos)
        if not m: break
        name, params = m.group(1), m.group(2)
        e1 = balanced(body, m.end() - 1, "{", "}")
        k = body.index("{", e1)
        e2 = balanced(body, k, "{", "}")
        bools = [p.split()[-1] for p in params.split(",") if p.strip().startswith("boolean")]
        allp = [p.split()[-1] for p in params.split(",") if p.strip()]
        prods[name] = (allp, bools, ExpParser(lex_expansion(body[k + 1:e2 - 1])).choice())
        pos = e2
    return prods


# ---------------------------------------------------------------------------
# Specialisation and simplification

def java_kind(text):
    t = text.strip()
    m = re.match(r"if\s*\(\s*!\s*(\w+)\s*\)\s*throw\b", t)
    if m: return ("guard", m.group(1))
    # A block that always throws, i.e. whose last top-level statement is a throw
    top, depth = "", 0
    for c in t:
        if c == "{": depth += 1
        elif c == "}": depth -= 1
        elif depth == 0: top += c
    stmts = [s.strip() for s in top.split(";") if s.strip()]
    if stmts and re.match(r"throw\b", stmts[-1]): return ("error",)
    return None


def specialise(prods):
    """Instances keyed by (name, bool values); bodies with guards resolved."""
    inst, work = OrderedDict(), list(ROOTS)
    while work:
        name, vals = work.pop(0)
        if (name, vals) in inst: continue
        allp, bools, body = prods[name]
        env = dict(zip(bools, vals))

        def sub(x):
            k = x[0]
            if k in ("seq", "alt"):
                items = [sub(y) for y in x[1]]
                if k == "seq" and any(y == VOID for y in items): return VOID
                return (k, [y for y in items if y is not None])
            if k in ("opt", "star", "plus"):
                y = sub(x[1]); return (k, y)
            if k == "java":
                jk = java_kind(x[1])
                if jk and jk[0] == "error": return VOID
                if jk and jk[0] == "guard": return None if env.get(jk[1], True) else VOID
                return None
            if k == "nt":
                callee = prods[x[1]]
                cvals = []
                for pname, arg in zip(callee[0], x[2]):
                    if pname in callee[1]:
                        cvals.append(env[arg] if arg in env else arg == "true")
                key = (x[1], tuple(cvals))
                if (name, x[1]) in OVERRIDES: return OVERRIDES[(name, x[1])]
                work.append(key)
                return ("nt", key)
            if k == "tok":
                if x[1] in LEGACY_TOKENS: return VOID
                return x
            return x
        inst[(name, vals)] = simplify(sub(body))
    return inst


def simplify(x):
    k = x[0]
    if k == "seq":
        items = []
        for y in (simplify(z) for z in x[1]):
            if y == VOID: return VOID
            if y[0] == "seq": items.extend(y[1])
            else: items.append(y)
        return items[0] if len(items) == 1 else ("seq", items)
    if k == "alt":
        items, has_eps = [], False
        for y in (simplify(z) for z in x[1]):
            if y == VOID: continue
            if y == EPS: has_eps = True; continue
            for z in (y[1] if y[0] == "alt" else [y]):
                if z not in items: items.append(z)
        if not items: return EPS if has_eps else VOID
        r = items[0] if len(items) == 1 else ("alt", items)
        return simplify(("opt", r)) if has_eps else r
    if k in ("opt", "star", "plus"):
        y = simplify(x[1])
        if y in (VOID, EPS): return EPS if k != "plus" else y
        if k == "opt" and y[0] in ("opt", "star"): return y
        if k == "opt" and y[0] == "plus": return ("star", y[1])
        if y[0] == "alt" and k in ("star", "opt"):
            # (a | b?)* etc.: inner optionals are redundant
            y = ("alt", [z[1] if z[0] == "opt" else z for z in y[1]])
        return (k, y)
    return x


def mapnt(x, f):
    k = x[0]
    if k in ("seq", "alt"): return (k, [mapnt(y, f) for y in x[1]])
    if k in ("opt", "star", "plus"): return (k, mapnt(x[1], f))
    if k == "nt": return f(x)
    return x


def refs(x, acc=None):
    acc = [] if acc is None else acc
    k = x[0]
    if k in ("seq", "alt"):
        for y in x[1]: refs(y, acc)
    elif k in ("opt", "star", "plus"): refs(x[1], acc)
    elif k == "nt": acc.append(x[1])
    return acc


def remove_void(inst):
    changed = True
    while changed:
        changed = False
        void = {key for key, b in inst.items() if b == VOID}
        for key, b in list(inst.items()):
            nb = simplify(mapnt(b, lambda n: VOID if n[1] in void else n))
            if nb != b: inst[key] = nb; changed = True
        for key in void:
            if key not in [r for k2 in ROOTS for r in [k2]]: inst.pop(key, None)


def merge_identical(inst):
    """Merge instances of the same production whose bodies are equal."""
    while True:
        canon = {}
        for key in inst: canon[key] = key
        groups = {}
        for (name, vals), b in inst.items():
            groups.setdefault((name, repr(b)), []).append((name, vals))
        changed = False
        for keys in groups.values():
            for k2 in keys[1:]:
                canon[k2] = keys[0]; changed = True
        if not changed: return
        for k2 in [k for k in canon if canon[k] != k]: inst.pop(k2)
        for key in inst: inst[key] = mapnt(inst[key], lambda n: ("nt", canon[n[1]]))


def inline_aliases(inst, notes):
    """Inline productions whose body is a single nonterminal or terminal,
    or only terminals (operator lists like EqNeq)."""
    def trivial(b):
        if b[0] in ("nt", "tok", "lit"): return True
        if b[0] == "alt": return all(y[0] in ("tok", "lit") for y in b[1])
        return False
    roots = set(ROOTS)
    while True:
        cands = [k for k, b in inst.items() if k not in roots and trivial(b)
                 and not (k[0] in RENAME and b[0] == "alt")
                 and inst[k] != ("nt", k)]
        if not cands: return
        k = cands[0]; b = inst.pop(k)
        for key in inst: inst[key] = simplify(mapnt(inst[key], lambda n: b if n[1] == k else n))


# ---------------------------------------------------------------------------
# Folding precedence chains

def level_of(key, inst):
    """Recognise one precedence level: returns (kind, ops, next) or None."""
    b = inst.get(key)
    me = ("nt", key)
    if b is None: return None
    if b[0] == "alt" and len(b[1]) == 2:      # op P | B   (prefix)
        for pre, nxt in (b[1], b[1][::-1]):
            if pre[0] == "seq" and pre[1][-1] == me and nxt[0] == "nt" and nxt != me \
                    and me not in pre[1][:-1]:
                return ("prefix", seq_items(pre[1][:-1]), nxt[1])
    if b[0] == "seq" and len(b[1]) == 2 and b[1][0][0] == "nt" and b[1][0] != me:
        B = b[1][0]; tail = b[1][1]
        if tail[0] in ("opt", "star"):
            t = seq_items([tail[1]])
            if t[-1] in (B, me) and B not in t[:-1] and me not in t[:-1]:
                kind = {("star", False): "left", ("opt", True): "right",
                        ("opt", False): "non-assoc", ("star", True): "right"}[(tail[0], t[-1] == me)]
                return (kind, t[:-1], B[1])
            if len(t) == 4 and t[1] == B and t[3] == me:
                return ("ternary", [t[0], t[2]], B[1])
    return None


def seq_items(items):
    out = []
    for y in items:
        out.extend(y[1] if y[0] == "seq" else [y])
    return out


def fold_prefix_ops(inst):
    """Undo the split of a prefix level into two productions, as in
        Not ::= NotOp | Equality        NotOp ::= '!' Not
    giving  Not ::= '!' Not | Equality  (a prefix level that fold_chains recognises).
    Elsewhere, a reference to NotOp lets the prefix operator be the operand of a
    tighter operator (e.g. "a = !b"): the usual reading of a precedence table, so
    such references are dropped. Returns the levels for which this was done."""
    reentrant = set()
    for p, b in list(inst.items()):
        if p not in inst or b[0] != "seq" or b[1][-1][0] != "nt": continue
        q = b[1][-1][1]
        qb = inst.get(q)
        if q == p or qb is None or qb[0] != "alt" or len(qb[1]) != 2 or ("nt", p) not in qb[1]:
            continue
        other = [y for y in qb[1] if y != ("nt", p)][0]
        inst[q] = ("alt", [("seq", b[1][:-1] + [("nt", q)]), other])
        del inst[p]
        reentrant.add(q)
        for key in inst:
            inst[key] = simplify(mapnt(inst[key], lambda n: VOID if n[1] == p else n))
    return reentrant


def fold_chains(inst, notes, reentrant=frozenset()):
    users = {}
    for key, b in inst.items():
        for r in refs(b):
            if r != key: users.setdefault(r, set()).add(key)
    nexts = {}
    for key in inst:
        lv = level_of(key, inst)
        if lv: nexts[key] = lv
    # A level's successor must be used by that level alone (else it is a nonterminal in its own right)
    for key in list(nexts):
        if users.get(nexts[key][2], set()) - {key}:
            nexts[key] = nexts[key][:2] + (None,)
    inner = {lv[2] for lv in nexts.values() if lv[2]}
    tables = []
    for head in [k for k in nexts if k not in inner]:
        chain, key = [], head
        while key in nexts:
            chain.append((key, nexts[key]))
            if nexts[key][2] is None: break
            key = nexts[key][2]
        if chain and chain[-1][1][2] is None:
            # Last level's successor is shared: keep it as the atom
            chain[-1] = (chain[-1][0], chain[-1][1][:2] + (level_of(chain[-1][0], inst)[2],))
        if len(chain) < 3: continue
        atom = chain[-1][1][2]
        levels = [c[0] for c in chain]
        me = ("nt", head)
        alts = []
        for _, (kind, ops, _) in chain:
            if kind == "prefix": alts.append(("seq", ops + [me]))
            elif kind == "ternary": alts.append(("seq", [me, ops[0], me, ops[1], me]))
            else: alts.append(("seq", [me] + ops + [me]))
        alts.append(("nt", atom))
        inst[head] = ("alt", alts)
        tables.append((head, [(kind, ops) for _, (kind, ops, _) in chain]))
        # A recursive-descent cascade only allows a prefix operator where its own level is
        # allowed: not as an operand of a tighter binary operator (unlike yacc-style precedence)
        for i, (lk, (kind, ops, _)) in enumerate(chain):
            if kind == "prefix" and lk not in reentrant and any(k2 != "prefix" for _, (k2, _, _) in chain[i + 1:]):
                notes.append(("prefix", head, ops))
        for k in levels[1:]:
            inst.pop(k, None)
        for key2 in list(inst):
            def f(n, key2=key2):
                if n[1] in levels[1:]:
                    notes.append((key2, n[1], head))
                    return me
                return n
            inst[key2] = mapnt(inst[key2], f)
    return tables


# ---------------------------------------------------------------------------
# Output

def make_names(inst):
    counts = {}
    for name, vals in inst: counts[name] = counts.get(name, 0) + 1
    names = {}
    for name, vals in inst:
        r = RENAME.get(name)
        if isinstance(r, dict) and vals in r: names[(name, vals)] = r[vals]; continue
        base = r if isinstance(r, str) else kebab(name)
        ctx = CONTEXTS.get(vals, "-".join(str(v) for v in vals))
        names[(name, vals)] = base + ("-" + ctx if ctx and counts[name] > 1 else "")
    return names


def kebab(name):
    for pre in ("Expression", "Identifier"):
        if name.startswith(pre) and len(name) > len(pre): name = name[len(pre):]
    return re.sub(r"(?<=[a-z])(?=[A-Z])", "-", name).lower()


def render(x, names, lits, prec=0):
    """prec: 0 top/alt context, 1 inside seq, 2 inside postfix."""
    k = x[0]
    if k == "alt":
        s = " | ".join(render(y, names, lits, 1) for y in x[1])
        return "( " + s + " )" if prec >= 1 else s
    if k == "seq":
        s = " ".join(r for r in (render(y, names, lits, 1) for y in x[1]) if r)
        return "( " + s + " )" if prec >= 2 and len(x[1]) > 1 else s
    if k in ("opt", "star", "plus"):
        return render(x[1], names, lits, 2) + {"opt": "?", "star": "*", "plus": "+"}[k]
    if k == "tok":
        if x[1] in REG_NAMES: return REG_NAMES[x[1]] or ""
        return "'" + lits.get(x[1], "<" + x[1] + ">") + "'"
    if k == "lit": return "'" + x[1] + "'"
    if k == "nt": return names[x[1]]
    return "?" + repr(x)


def render_rule(name, b, names, lits, width=100):
    lhs = name + " ::= "
    one = render(b, names, lits)
    if len(lhs) + len(one) <= width or b[0] != "alt":
        return lhs + one
    pad = " " * (len(lhs) - 2) + "| "
    return lhs + ("\n" + pad).join(render(y, names, lits, 0 if y[0] != "alt" else 1) for y in b[1])


def main():
    text = open(sys.argv[1]).read()
    lits = parse_tokens(text)
    prods = parse_productions(text)
    notes = []
    inst = specialise(prods)
    remove_void(inst)
    merge_identical(inst)
    inline_aliases(inst, notes)
    merge_identical(inst)
    reentrant = fold_prefix_ops(inst)
    tables = fold_chains(inst, notes, reentrant)
    inline_aliases(inst, notes)
    # Drop unreachable
    seen, work = set(), list(ROOTS)
    while work:
        k = work.pop()
        if k in seen or k not in inst: continue
        seen.add(k); work.extend(refs(inst[k]))
    order = [k for k in inst if k in seen]
    # Order: depth-first from the roots
    dfs, stack = [], list(reversed(ROOTS))
    while stack:
        k = stack.pop()
        if k in dfs or k not in inst: continue
        dfs.append(k)
        stack.extend(reversed([r for r in refs(inst[k]) if r not in dfs]))
    names = make_names({k: None for k in dfs})
    print("# PRISM grammar (generated)\n")
    print("Generated by `jj2ebnf.py` from `%s`. Do not edit.\n" % sys.argv[1].split("/")[-1])
    print("```text")
    for k in dfs:
        print(render_rule(names[k], inst[k], names, lits))
    print("```\n")
    shown = OrderedDict()
    for head, levels in tables:
        if head not in names: continue
        rows = tuple("| %d | `%s` | %s |" % (i, render(("seq", ops), names, lits).replace("|", "\\|"), kind)
                     for i, (kind, ops) in enumerate(levels, 1))
        shown.setdefault(rows, []).append(names[head])
    for rows, heads in shown.items():
        print("Precedence in %s, from loosest to tightest:\n" % ", ".join("`%s`" % h for h in heads))
        print("| Level | Operators | Kind |\n|---|---|---|")
        print("\n".join(rows)); print()
    if notes:
        print("Notes:\n")
        for n in OrderedDict.fromkeys((a, b, repr(c)) for a, b, c in notes):
            a, lv, h = n[0], n[1], eval(n[2])
            if a == "prefix":
                if lv not in names: continue
                print("- In `%s`, prefix operator `%s` (and its operand) can only be an operand of looser operators, "
                      "or in brackets: the precedence table alone would allow more" % (names[lv], render(("seq", h), names, lits)))
                continue
            print("- `%s` refers to a precedence level of `%s` (`%s`), shown as `%s`"
                  % (names.get(a, a), names[h], lv[0], names[h]))
    legacy = sorted("`%s`" % lits.get(t, t) for t in LEGACY_TOKENS)
    print("\nLegacy syntax left out: alternatives using %s." % ", ".join(legacy))


if __name__ == "__main__":
    main()
