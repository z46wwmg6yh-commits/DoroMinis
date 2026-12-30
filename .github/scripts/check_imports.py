#!/usr/bin/env python3
"""Pre-push import check — prevents the repeated 'Unresolved reference' CI breakage.

Doro's recurring mistake: adding Compose widgets / new project classes to a Kotlin
file without adding the import, which breaks the build ~10 minutes later.

Usage:
  check_imports.py [--all] [files...]
  default = files changed vs HEAD~1; --all = every .kt under src/android/app/src/main/java
Exit 0 when clean, 1 with a list when something is used but not imported.
"""
import os
import re
import subprocess
import sys

# Well-known Compose / Android symbols used by this app.
KNOWN = [
    'TextButton', 'OutlinedButton', 'FilledTonalButton', 'IconButton', 'Icon', 'Button',
    'Text', 'OutlinedTextField', 'TextField', 'Switch', 'Checkbox', 'AlertDialog',
    'MaterialTheme', 'HorizontalDivider', 'VerticalDivider', 'CircularProgressIndicator',
    'LinearProgressIndicator', 'LazyColumn', 'LazyRow', 'Surface', 'Card', 'Scaffold',
    'LaunchedEffect', 'DisposableEffect', 'remember', 'rememberSaveable', 'mutableStateOf',
    'rememberCoroutineScope', 'derivedStateOf', 'Modifier', 'Column', 'Row', 'Box', 'Spacer',
    'stringResource', 'LocalContext', 'collectAsState',
]
STDLIB = {'List', 'MutableList', 'Map', 'MutableMap', 'Set', 'MutableSet', 'Array', 'Pair', 'Triple',
           'ByteArray', 'IntArray', 'LongArray', 'FloatArray', 'DoubleArray', 'BooleanArray', 'ShortArray', 'CharArray', 'Byte', 'Int', 'Short', 'Long', 'Float', 'Double', 'Boolean', 'Char', 'StringBuilder',
           'Result', 'Lazy', 'Sequence', 'Iterable', 'Collection', 'CharSequence', 'Any', 'Unit', 'Nothing',
           'Int', 'Short', 'Byte', 'Char', 'Number', 'Comparable', 'Regex', 'StringBuilder', 'StringBuffer',
           'ArrayList', 'HashMap', 'HashSet', 'LinkedHashMap', 'LinkedHashSet', 'Iterator', 'Runnable',
           'Deprecated', 'JvmStatic', 'JvmField', 'JvmOverloads', 'Suppress', 'Throws', 'Volatile',
           'OptIn', 'ExperimentalMaterial3Api', 'ExperimentalFoundationApi', 'ExperimentalLayoutApi'}
JAVA_LANG = {'System', 'String', 'Integer', 'Long', 'Boolean', 'Double', 'Float', 'Math',
             'Thread', 'Exception', 'RuntimeException', 'Throwable', 'CharSequence', 'Object',
             'Error', 'IllegalArgumentException', 'IllegalStateException', 'Class', 'Character',
             'Runtime', 'Process', 'ProcessBuilder', 'ThreadLocal', 'ClassLoader'}

IMPORT_RE = re.compile(r'^\s*import\s+([\w.]+)', re.M)
PKG_RE = re.compile(r'^\s*package\s+([\w.]+)', re.M)
DECL_RE = re.compile(
    r'^\s*(?:@\w+\s+)*(?:internal |private |public |open |abstract |sealed |data |enum |annotation |expect |actual )*'
    r'(?:class|object|interface|fun|val|var|typealias)\s+([A-Z]\w*)', re.M)
IDENT_RE = re.compile(r'\b([A-Z][A-Za-z0-9_]{2,})\b')


def _find_root():
    d = os.path.dirname(os.path.abspath(__file__))
    for _ in range(8):
        if os.path.isdir(os.path.join(d, 'src', 'android', 'app', 'src', 'main', 'java')):
            return d
        d = os.path.dirname(d)
    here = os.path.dirname(os.path.abspath(__file__))
    return os.path.abspath(os.path.join(here, '..', 'repos', 'xiki45-prose'))


ROOT = _find_root()
JAVA_SRC = os.path.join(ROOT, 'src', 'android', 'app', 'src', 'main', 'java')


def declared_by_package():
    out = {}
    for dirpath, _, files in os.walk(JAVA_SRC):
        for fn in files:
            if not fn.endswith('.kt'):
                continue
            try:
                s = open(os.path.join(dirpath, fn), encoding='utf-8', errors='replace').read()
            except OSError:
                continue
            m = PKG_RE.search(s)
            if not m:
                continue
            pkg = m.group(1)
            for d in DECL_RE.finditer(s):
                out[(pkg, d.group(1))] = True
    return out


def strip_noise(src):
    """Drop comments and string literals so words in prose are not flagged."""
    src = re.sub(r'/\*.*?\*/', ' ', src, flags=re.S)
    src = re.sub(r'//[^\n]*', ' ', src)
    src = re.sub(r'""".*?"""', ' ', src, flags=re.S)
    src = re.sub(r'"(?:\\.|[^"\\])*"', ' ', src)
    return src


def check(files, declared):
    problems = []
    declared_names = {n for (_p, n) in declared}
    for f in files:
        if not f.endswith('.kt') or not os.path.exists(f):
            continue
        raw = open(f, encoding='utf-8', errors='replace').read()
        imports = IMPORT_RE.findall(raw)
        # A wildcard import (`pkg.*`) makes every name from that package
        # visible; without resolving it per package, treat the file as
        # "everything imported" to avoid false positives.
        if any(imp.endswith('.') or imp.endswith('.*') for imp in imports):
            continue
        imported = {imp.split('.')[-1] for imp in imports}
        pkg_m = PKG_RE.search(raw)
        if not pkg_m:
            continue
        pkg = pkg_m.group(1)
        s = strip_noise(raw)
        idents = set(IDENT_RE.findall(s))
        cands = (idents & set(KNOWN)) | (idents & declared_names)
        for sym in sorted(cands):
            if sym in imported or sym in JAVA_LANG or sym in STDLIB or (pkg, sym) in declared or sym.isupper():
                continue
            if re.search(r'(?<![\w.])' + re.escape(sym) + r'\s*[\(.:<]', s):
                kind = 'compose symbol used without import' if sym in KNOWN else 'project class used without import'
                problems.append((f, sym, kind))
    return problems


def changed_files():
    try:
        out = subprocess.check_output(['git', '-C', ROOT, 'diff', '--name-only', 'HEAD~1', 'HEAD'],
                                      text=True, stderr=subprocess.DEVNULL)
        return [os.path.join(ROOT, rel) for rel in out.splitlines() if rel.endswith('.kt')]
    except Exception:
        return []


def all_files():
    res = []
    for dirpath, _, files in os.walk(JAVA_SRC):
        res += [os.path.join(dirpath, fn) for fn in files if fn.endswith('.kt')]
    return res


if __name__ == '__main__':
    args = [a for a in sys.argv[1:] if not a.startswith('--')]
    files = args or (all_files() if '--all' in sys.argv else changed_files())
    if not files:
        print('check_imports: no files'); sys.exit(0)
    probs = check(files, declared_by_package())
    if probs:
        for f, sym, why in probs[:60]:
            print('MISSING IMPORT: %s uses %s (%s)' % (os.path.basename(f), sym, why))
        print('check_imports: %d problem(s)' % len(probs)); sys.exit(1)
    print('check_imports: OK (%d files)' % len(files))
