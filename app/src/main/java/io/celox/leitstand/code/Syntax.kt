package io.celox.leitstand.code

/** A coloured stretch of a code line. */
data class Token(val start: Int, val end: Int, val type: Type) {
    /** [Key]: names in data files (JSON, YAML, CSS properties) and tag names; [Attribute]: attributes and shell variables. */
    enum class Type { Keyword, Str, Comment, Number, TypeName, Annotation, Function, Key, Attribute }
}

/*
 * What the language table is made of. Outside [Syntax] on purpose: the table must not need the object
 * that holds the table, or whichever of the two is loaded first sees the other half-built.
 */
private val DOUBLE = Syntax.Quote("\"")
private val SINGLE = Syntax.Quote("'")
private val DOUBLE_LINES = Syntax.Quote("\"", multiline = true)
private val SINGLE_LINES = Syntax.Quote("'", multiline = true)
private val SINGLE_RAW = Syntax.Quote("'", multiline = true, escape = false)
private val TRIPLE = Syntax.Quote("\"\"\"", multiline = true)
private val TRIPLE_SINGLE = Syntax.Quote("'''", multiline = true)
private val TRIPLE_RAW = Syntax.Quote("\"\"\"", multiline = true, escape = false)
private val BACKTICK = Syntax.Quote("`", multiline = true)
private val BACKTICK_RAW = Syntax.Quote("`", multiline = true, escape = false)
private val SLASHES = listOf("//")
private val HASH = listOf("#")
private val STARS = "/*" to "*/"

private fun kw(s: String) = s.split(' ').toSet()

/**
 * A small highlighter for the languages agents usually write. Line by line; [Syntax.State] carries
 * what is still open (a comment, a text over several lines, a script inside HTML) to the next line.
 * It colours, it does not parse: wrong colours are the worst case. Every look ahead is bounded, so a
 * line of two million characters costs no more than its length.
 */
object Syntax {
    /** A text literal. [multiline]: it may run over line ends; [escape]: a backslash hides the next character. */
    data class Quote(val open: String, val close: String = open, val multiline: Boolean = false, val escape: Boolean = true)

    enum class Family { Plain, Code, Yaml, Ini, Css, Markup, Diff }

    enum class Lang(
        val family: Family,
        val keywords: Set<String> = emptySet(),
        val line: List<String> = emptyList(),
        val block: Pair<String, String>? = null,
        /** Longest opening first: `"""` before `"`. */
        val quotes: List<Quote> = emptyList(),
        val annotation: Char? = null,
        /** 'a' is one character, a lone ' is something else (a Rust lifetime). */
        val chars: Boolean = false,
        /** A `#` starts a comment only at the start of a word (`$#`, `${x#y}`). */
        val spacedComment: Boolean = false,
        val ignoreCase: Boolean = false,
        /** Colour names before `(` as functions and capitalised names as types. */
        val names: Boolean = true,
        /** `$name` is a variable. */
        val variables: Boolean = false,
        /** `/…/` can be a regular expression. */
        val regex: Boolean = false,
        /** What follows a name to make it a key. */
        val keySign: Char? = null,
        /** `<<WORD` starts a text that ends at a line with WORD. */
        val heredoc: Boolean = false,
    ) {
        Kotlin(Family.Code, kw("package import class interface object fun val var if else when for while do return break continue try catch finally throw is as in out by data sealed enum open override private protected internal public abstract final companion inline suspend operator infix lateinit const typealias this super null true false init get set where reified vararg expect actual crossinline noinline annotation value"), SLASHES, STARS, listOf(TRIPLE_RAW, DOUBLE), '@', chars = true),
        Java(Family.Code, kw("package import class interface enum extends implements new return if else for while do switch case default break continue try catch finally throw throws static final private protected public abstract void int long short byte char boolean float double this super null true false instanceof synchronized volatile transient var record sealed permits yield native assert"), SLASHES, STARS, listOf(TRIPLE, DOUBLE), '@', chars = true),
        Scala(Family.Code, kw("package import class trait object extends with def val var lazy if else match case for while do yield return try catch finally throw new this super null true false implicit given using override private protected sealed abstract final type enum then end extension"), SLASHES, STARS, listOf(TRIPLE_RAW, DOUBLE), '@', chars = true),
        Groovy(Family.Code, kw("package import class interface def if else for while return new static final private protected public void int boolean this super null true false in as try catch finally throw switch case default break continue extends implements"), SLASHES, STARS, listOf(TRIPLE, TRIPLE_SINGLE, DOUBLE, SINGLE), '@'),
        Dart(Family.Code, kw("import export library part class mixin enum extension extends implements with abstract final const var late required static void int double num bool dynamic return if else for while do switch case default break continue try catch on finally throw rethrow new this super null true false async await yield is as in get set factory typedef sealed base"), SLASHES, STARS, listOf(TRIPLE, TRIPLE_SINGLE, DOUBLE, SINGLE), '@'),
        CSharp(Family.Code, kw("using namespace class struct interface enum record public private protected internal static readonly const sealed abstract virtual override partial async await void int long short byte char bool float double decimal string object var new return if else for foreach in while do switch case default break continue try catch finally throw this base null true false is as out ref params get set init where yield lock delegate event operator typeof nameof"), SLASHES, STARS, listOf(TRIPLE_RAW, DOUBLE), chars = true),
        Script(Family.Code, kw("import export from as default function return const let var if else for while do switch case break continue try catch finally throw new class extends super this null undefined true false typeof instanceof in of async await yield static get set interface type enum implements readonly public private protected declare namespace keyof void never any unknown delete satisfies abstract string number boolean"), SLASHES, STARS, listOf(DOUBLE, SINGLE, BACKTICK), '@', regex = true),
        Python(Family.Code, kw("import from as def class return if elif else for while in not and or is None True False try except finally raise with lambda yield pass break continue global nonlocal async await self assert del match case"), HASH, null, listOf(TRIPLE, TRIPLE_SINGLE, DOUBLE, SINGLE), '@'),
        Go(Family.Code, kw("package import func var const type struct interface map chan go defer return if else for range switch case default break continue select fallthrough goto nil true false string int int64 int32 uint uint64 byte rune bool float64 float32 error any"), SLASHES, STARS, listOf(DOUBLE, BACKTICK_RAW), chars = true),
        Rust(Family.Code, kw("fn let mut const static struct enum impl trait pub use mod crate self super return if else match for while loop in break continue as where move ref async await dyn unsafe type true false Some None Ok Err i8 i16 i32 i64 isize u8 u16 u32 u64 usize f32 f64 bool char str"), SLASHES, STARS, listOf(DOUBLE_LINES), '#', chars = true),
        Swift(Family.Code, kw("import class struct enum protocol extension func var let return if else guard switch case default for while in break continue throw throws try catch do self super nil true false init deinit static private public internal fileprivate override mutating some any async await actor where lazy weak final associatedtype typealias"), SLASHES, STARS, listOf(TRIPLE, DOUBLE), '@'),
        C(Family.Code, kw("include define ifdef ifndef endif if else for while do switch case default break continue return struct union enum typedef static const extern void int long short char float double unsigned signed sizeof class public private protected virtual namespace using template typename new delete this nullptr true false auto bool constexpr override inline volatile goto try catch throw operator friend explicit noexcept"), SLASHES, STARS, listOf(DOUBLE), '#', chars = true),
        Zig(Family.Code, kw("const var fn pub return if else while for switch break continue defer errdefer try catch orelse struct enum union error test comptime inline extern export usingnamespace undefined null true false void bool anytype and or unreachable"), SLASHES, null, listOf(DOUBLE), '@', chars = true),
        Php(Family.Markup),
        PhpCode(Family.Code, kw("namespace use class interface trait enum extends implements abstract final public private protected static readonly const function fn return if else elseif endif for foreach endforeach while endwhile do switch case default break continue try catch finally throw new clone instanceof echo print require require_once include include_once null true false array string int float bool void mixed self parent as match global isset unset empty yield"), listOf("//", "#"), STARS, listOf(DOUBLE_LINES, SINGLE_LINES), variables = true, ignoreCase = true),
        Ruby(Family.Code, kw("require require_relative module class def end if elsif else unless case when then while until for in do begin rescue ensure raise return yield break next redo self super nil true false and or not attr_accessor attr_reader attr_writer include extend private protected public lambda proc puts alias"), HASH, "=begin" to "=end", listOf(DOUBLE_LINES, SINGLE_LINES, Quote("`")), '@', spacedComment = true, regex = true, heredoc = true),
        Perl(Family.Code, kw("use no package sub my our local return if elsif else unless while until for foreach last next print die warn undef and or not eq ne lt gt cmp"), HASH, null, listOf(DOUBLE, SINGLE), spacedComment = true, variables = true, regex = true),
        Lua(Family.Code, kw("local function end if then else elseif for while do repeat until return break in and or not nil true false goto"), listOf("--"), "--[[" to "]]", listOf(Quote("[[", "]]", multiline = true, escape = false), DOUBLE, SINGLE)),
        Elixir(Family.Code, kw("defmodule def defp defmacro defstruct do end if else unless case cond fn when with for in use import alias require nil true false and or not try rescue catch raise receive after"), HASH, null, listOf(TRIPLE, DOUBLE_LINES, SINGLE), '@', spacedComment = true),
        Haskell(Family.Code, kw("module import qualified as hiding where let in case of if then else do data type newtype class instance deriving infixl infixr forall"), listOf("--"), "{-" to "-}", listOf(DOUBLE), chars = true),
        R(Family.Code, kw("function if else for while repeat break next return in TRUE FALSE NULL NA Inf library require"), HASH, null, listOf(DOUBLE_LINES, SINGLE_LINES)),
        Nix(Family.Code, kw("let in with rec inherit if then else import assert true false null or"), HASH, STARS, listOf(Quote("''", multiline = true, escape = false), DOUBLE_LINES), names = false, keySign = '='),
        Terraform(Family.Code, kw("resource data variable output module provider terraform locals for in if true false null"), listOf("#", "//"), STARS, listOf(DOUBLE), keySign = '='),
        GraphQl(Family.Code, kw("type input enum interface union scalar query mutation subscription fragment on extend schema directive implements true false null"), HASH, null, listOf(TRIPLE, DOUBLE), '@', keySign = ':'),
        Proto(Family.Code, kw("syntax package import option message enum service rpc returns repeated optional required oneof map reserved extend stream string bytes bool int32 int64 uint32 uint64 double float true false"), SLASHES, STARS, listOf(DOUBLE, SINGLE)),
        Shell(Family.Code, kw("if then else elif fi for while until do done case esac in function return local export readonly set unset shift exit echo source select trap eval exec cd declare alias printf read"), HASH, null, listOf(SINGLE_RAW), spacedComment = true, names = false, variables = true, heredoc = true),
        PowerShell(Family.Code, kw("function param if else elseif foreach for while do until switch return break continue try catch finally throw begin process end in filter class using"), HASH, "<#" to "#>", listOf(Quote("\"", escape = false), Quote("'", escape = false)), ignoreCase = true, variables = true),
        Batch(Family.Code, kw("echo set if else for in do goto call exit not exist errorlevel setlocal endlocal pause cd copy del mkdir start off on"), listOf("::", "rem ", "REM "), null, listOf(Quote("\"", escape = false)), names = false, ignoreCase = true),
        Docker(Family.Code, kw("FROM AS RUN CMD LABEL EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG ONBUILD STOPSIGNAL HEALTHCHECK SHELL"), HASH, null, listOf(DOUBLE, SINGLE), spacedComment = true, names = false, variables = true),
        Make(Family.Code, kw("ifeq ifneq ifdef ifndef else endif include define endef export override"), HASH, null, listOf(DOUBLE, SINGLE), spacedComment = true, names = false, variables = true, keySign = ':'),
        Sql(Family.Code, kw("select from where insert into values update set delete create table alter drop index join left right inner outer full cross on group by order having limit offset and or not null as distinct primary key foreign references unique default check constraint if exists case when then else end union all with recursive returning view trigger function begin commit rollback transaction in is like between asc desc integer text real blob varchar boolean timestamp serial bigint int add column cascade using over partition"), listOf("--"), STARS, listOf(Quote("'", multiline = true, escape = false), Quote("\"", escape = false)), ignoreCase = true),
        Json(Family.Code, kw("true false null"), SLASHES, STARS, listOf(DOUBLE, SINGLE), names = false, keySign = ':'),
        Toml(Family.Code, kw("true false inf nan"), HASH, null, listOf(TRIPLE, Quote("'''", multiline = true, escape = false), DOUBLE, Quote("'", escape = false)), names = false, keySign = '='),
        Conf(Family.Code, kw("on off true false yes no"), HASH, null, listOf(DOUBLE), spacedComment = true, names = false, variables = true),
        Css(Family.Css),
        Scss(Family.Css),
        Yaml(Family.Yaml),
        Ini(Family.Ini),
        Html(Family.Markup),
        Vue(Family.Markup),
        Xml(Family.Markup),
        Diff(Family.Diff),
        Plain(Family.Plain),
    }

    private val BY_EXT: Map<String, Lang> = buildMap {
        fun put(l: Lang, exts: String) = exts.split(' ').forEach { put(it, l) }
        put(Lang.Kotlin, "kt kts")
        put(Lang.Java, "java")
        put(Lang.Scala, "scala sc")
        put(Lang.Groovy, "groovy gradle")
        put(Lang.Dart, "dart")
        put(Lang.CSharp, "cs csx")
        put(Lang.Script, "js jsx ts tsx mjs cjs mts cts")
        put(Lang.Python, "py pyi pyw")
        put(Lang.Go, "go mod")
        put(Lang.Rust, "rs")
        put(Lang.Swift, "swift")
        put(Lang.C, "c h cc cpp cxx hpp hh m mm ino glsl metal")
        put(Lang.Zig, "zig")
        put(Lang.Php, "php phtml")
        put(Lang.Ruby, "rb rake gemspec podspec")
        put(Lang.Perl, "pl pm")
        put(Lang.Lua, "lua")
        put(Lang.Elixir, "ex exs")
        put(Lang.Haskell, "hs")
        put(Lang.R, "r")
        put(Lang.Nix, "nix")
        put(Lang.Terraform, "tf tfvars hcl")
        put(Lang.GraphQl, "graphql gql")
        put(Lang.Proto, "proto")
        put(Lang.Shell, "sh bash zsh fish command bashrc zshrc profile bash_profile zprofile zshenv bash_aliases")
        put(Lang.PowerShell, "ps1 psm1")
        put(Lang.Batch, "bat cmd")
        put(Lang.Docker, "dockerfile containerfile")
        put(Lang.Make, "mk makefile")
        put(Lang.Sql, "sql")
        put(Lang.Json, "json jsonl jsonc json5 ndjson geojson webmanifest ipynb prettierrc eslintrc map")
        put(Lang.Toml, "toml")
        put(Lang.Conf, "conf gitignore dockerignore gitattributes npmignore")
        put(Lang.Css, "css")
        put(Lang.Scss, "scss sass less")
        put(Lang.Yaml, "yml yaml")
        put(Lang.Ini, "ini cfg properties env editorconfig gitconfig gitmodules npmrc service timer socket target desktop")
        put(Lang.Html, "html htm xhtml")
        put(Lang.Vue, "vue svelte astro")
        put(Lang.Xml, "xml svg plist xsd xsl rss storyboard xib csproj entitlements")
        put(Lang.Diff, "diff patch")
    }

    private val BY_NAME = mapOf(
        "makefile" to Lang.Make, "gnumakefile" to Lang.Make, "dockerfile" to Lang.Docker, "containerfile" to Lang.Docker,
        "gemfile" to Lang.Ruby, "rakefile" to Lang.Ruby, "podfile" to Lang.Ruby, "vagrantfile" to Lang.Ruby, "fastfile" to Lang.Ruby,
        "cargo.lock" to Lang.Toml, "uv.lock" to Lang.Toml, "poetry.lock" to Lang.Toml, "composer.lock" to Lang.Json,
        "yarn.lock" to Lang.Yaml, "podfile.lock" to Lang.Yaml, "go.sum" to Lang.Plain, "crontab" to Lang.Conf,
    )

    private val ALIASES = mapOf(
        "kotlin" to "kt", "javascript" to "js", "node" to "js", "typescript" to "ts", "python" to "py", "python3" to "py",
        "rust" to "rs", "shell" to "sh", "console" to "sh", "shellsession" to "sh", "terminal" to "sh", "golang" to "go",
        "csharp" to "cs", "c#" to "cs", "c++" to "cpp", "objective-c" to "m", "objc" to "m", "ruby" to "rb", "perl" to "pl",
        "powershell" to "ps1", "haskell" to "hs", "elixir" to "ex", "terraform" to "tf", "make" to "mk", "docker" to "dockerfile",
        "nginx" to "conf", "apache" to "conf", "systemd" to "ini", "dotenv" to "env", "protobuf" to "proto",
    )

    /** The language of a file by its name; [firstLine] decides when the name says nothing (`#!/bin/sh`). */
    fun lang(path: String, firstLine: String? = null): Lang {
        val name = path.substringAfterLast('/').lowercase()
        BY_NAME[name]?.let { return it }
        if (name.startsWith("dockerfile.")) return Lang.Docker
        if (name.startsWith(".env.")) return Lang.Ini
        BY_EXT[name.substringAfterLast('.', "")]?.let { return it }
        return firstLine?.let(::byFirstLine) ?: Lang.Plain
    }

    private fun byFirstLine(line: String): Lang? {
        if (line.startsWith("<?xml")) return Lang.Xml
        if (line.startsWith("<!doctype html", ignoreCase = true)) return Lang.Html
        if (!line.startsWith("#!")) return null
        // "#!/usr/bin/env -S python3 -u" names the program somewhere among its words.
        for (word in line.drop(2).take(200).split(' ', '/')) {
            when (word.trimEnd { it.isDigit() || it == '.' }) {
                "sh", "bash", "zsh", "dash", "ksh", "fish" -> return Lang.Shell
                "python" -> return Lang.Python
                "node", "deno", "bun" -> return Lang.Script
                "ruby" -> return Lang.Ruby
                "perl" -> return Lang.Perl
                "php" -> return Lang.Php
                "lua" -> return Lang.Lua
                "swift" -> return Lang.Swift
            }
        }
        return null
    }

    /** The language named at a Markdown code block (```` ```kotlin ````). */
    fun fence(info: String?): Lang {
        val word = info?.trim()?.trimStart('{', '.')?.takeWhile { !it.isWhitespace() && it != ',' && it != '{' && it != '}' && it != ':' }?.lowercase()
        if (word.isNullOrEmpty()) return Lang.Plain
        return BY_EXT[ALIASES[word] ?: word] ?: Lang.Plain
    }

    /** What is open at the end of a line. */
    data class State(
        val inBlock: Boolean = false,
        val quote: Quote? = null,
        val heredoc: String? = null,
        /** Shell: the quotes and brackets still open inside a text, outermost first. */
        val nest: String = "",
        /** YAML: lines indented deeper than this belong to a `|` or `>` text; -1: none. */
        val scalarIndent: Int = -1,
        /** Inside a file that mixes tags and code: where in it we are is known. */
        val markup: Boolean = false,
        val inTag: Boolean = false,
        /** The language that starts once the open tag ends (`<script …`). */
        val upcoming: Lang? = null,
        val embedded: Lang? = null,
        val embeddedEnd: String = "",
        val inner: State? = null,
    ) {
        fun withoutStrings(): State = copy(quote = null, heredoc = null, nest = "", scalarIndent = -1, inner = inner?.withoutStrings())
    }

    /** The state at the very start of a file (a diff starts in the middle, with `State()`). */
    fun start(lang: Lang): State = State(markup = lang.family == Family.Markup)

    fun tokens(text: String, lang: Lang, state: State = State()): Pair<List<Token>, State> = if (text.length > MAX_LINE) emptyList<Token>() to state else when (lang.family) {
        Family.Plain -> emptyList<Token>() to state
        Family.Code -> code(text, lang, state)
        Family.Yaml -> yaml(text, state)
        Family.Ini -> ini(text) to state
        Family.Css -> css(text, lang, state)
        Family.Markup -> markup(text, lang, state)
        Family.Diff -> diff(text) to state
    }

    // ---- shared helpers ----

    /** Longer lines keep their text but get no colours. */
    const val MAX_LINE = 200_000

    /** Longest stretch looked at to decide what something is. */
    private const val LOOK = 300

    private fun isWord(c: Char) = c.isLetterOrDigit() || c == '_'

    /** The end of the text literal whose content starts at [from], or -1 when it is not closed in this line. */
    private fun closing(s: String, q: Quote, from: Int): Int {
        var j = from
        while (j < s.length) {
            if (q.escape && s[j] == '\\') { j += 2; continue }
            if (s.startsWith(q.close, j)) return j + q.close.length
            j++
        }
        return -1
    }

    /** The first character after spaces, or null. */
    private fun next(s: String, from: Int): Char? {
        for (j in from until minOf(s.length, from + LOOK)) if (s[j] != ' ' && s[j] != '\t') return s[j]
        return null
    }

    private fun previous(s: String, before: Int): Char? {
        for (j in before - 1 downTo maxOf(0, before - LOOK)) if (s[j] != ' ' && s[j] != '\t') return s[j]
        return null
    }

    private fun numberEnd(s: String, from: Int): Int {
        var j = from + 1
        while (j < s.length && (isWord(s[j]) || (s[j] == '.' && j + 1 < s.length && s[j + 1].isDigit()))) j++
        return j
    }

    private val NUMBER = Regex("""[-+]?(\d[\d_]*(\.\d+)?([eE][-+]?\d+)?|0x[0-9a-fA-F]+)""")
    private val CONSTANTS = setOf("true", "false", "null", "yes", "no", "on", "off", "~")

    private fun scalarType(s: String): Token.Type? = when {
        s.length > 40 -> null
        s.lowercase() in CONSTANTS -> Token.Type.Keyword
        NUMBER.matches(s) -> Token.Type.Number
        else -> null
    }

    // ---- programming languages, JSON, TOML ----

    private val TOML_HEADER = Regex("""\s*\[\[?[^\[\],=]{1,200}]]?\s*(#.*)?""")
    private val HEREDOC = Regex("""<<[-~]?(['"]?)([A-Za-z_][A-Za-z0-9_]{0,60})\1""")

    private fun code(text: String, lang: Lang, state: State): Pair<List<Token>, State> {
        val out = ArrayList<Token>()
        val n = text.length
        var i = 0
        var inBlock = state.inBlock
        var heredoc = state.heredoc
        if (heredoc != null) {
            if (n > 0) out += Token(0, n, Token.Type.Str)
            return out to if (text.trim() == heredoc) State() else state
        }
        state.quote?.let { q ->
            val end = closing(text, q, 0)
            val stop = if (end < 0) n else end
            if (stop > 0) out += Token(0, stop, Token.Type.Str)
            if (end < 0) return out to state
            i = end
        }
        if (state.nest.isNotEmpty()) {
            val (end, nest) = shellText(text, 0, state.nest)
            if (end > 0) out += Token(0, end, Token.Type.Str)
            if (nest.isNotEmpty()) return out to state.copy(nest = nest)
            i = end
        }
        if (lang == Lang.Toml && i == 0 && next(text, 0) == '[' && n <= LOOK && TOML_HEADER.matches(text)) {
            val end = text.indexOf(']').let { if (it + 1 < n && text[it + 1] == ']') it + 2 else it + 1 }
            out += Token(text.indexOf('['), end, Token.Type.TypeName)
            i = end
        }
        scan@ while (i < n) {
            val c = text[i]
            val block = lang.block
            if (block != null && (inBlock || text.startsWith(block.first, i))) {
                val from = if (inBlock) i else i + block.first.length
                val end = text.indexOf(block.second, from)
                val stop = if (end < 0) n else end + block.second.length
                out += Token(i, stop, Token.Type.Comment)
                inBlock = end < 0
                i = stop
                continue
            }
            if (c == ' ') { i++; continue }
            if (lang.line.any { text.startsWith(it, i) } && (!lang.spacedComment || i == 0 || text[i - 1] in " \t;(")) {
                out += Token(i, n, Token.Type.Comment)
                break
            }
            if (c == '\\' && (lang == Lang.Shell || lang == Lang.Make)) { i += 2; continue }
            if (lang.heredoc && c == '<' && text.startsWith("<<", i) && (i == 0 || text[i - 1] == ' ' || text[i - 1] == '=')) {
                val m = HEREDOC.matchAt(text, i)
                if (m != null) {
                    heredoc = m.groupValues[2]
                    out += Token(i, m.range.last + 1, Token.Type.Str)
                    i = m.range.last + 1
                    continue
                }
            }
            if (lang == Lang.Shell && c == '"') {
                val (end, nest) = shellText(text, i + 1, "\"")
                out += Token(i, end, Token.Type.Str)
                if (nest.isNotEmpty()) return out to State(nest = nest, heredoc = heredoc)
                i = end
                continue
            }
            if (lang == Lang.Sql && text.startsWith("$$", i)) {
                // A text in dollar signs. Left open it is the body of a function, and that is code.
                val end = text.indexOf("$$", i + 2)
                if (end > 0) { out += Token(i, end + 2, Token.Type.Str); i = end + 2; continue }
                i += 2
                continue
            }
            for (q in lang.quotes) {
                if (!text.startsWith(q.open, i)) continue
                val end = closing(text, q, i + q.open.length)
                val stop = if (end < 0) n else end
                val key = lang.keySign != null && next(text, stop) == lang.keySign
                out += Token(i, stop, if (key) Token.Type.Key else Token.Type.Str)
                if (end < 0 && q.multiline) return out to State(quote = q)
                i = stop
                continue@scan
            }
            if (c == '\'' && lang.chars) {
                // 'a', '\n', '\u0041': a character. Anything else is an apostrophe or a Rust lifetime.
                val escaped = i + 1 < n && text[i + 1] == '\\'
                val last = if (escaped) i + 11 else if (i + 1 < n && text[i + 1].isHighSurrogate()) i + 3 else i + 2
                val close = (i + (if (escaped) 3 else 2)..minOf(last, n - 1)).firstOrNull { text[it] == '\'' }
                if (close != null) { out += Token(i, close + 1, Token.Type.Str); i = close + 1; continue }
            }
            if (c == '/' && lang.regex) {
                val end = regexEnd(text, i)
                if (end > 0) { out += Token(i, end, Token.Type.Str); i = end; continue }
            }
            if (c == '$' && lang.variables) {
                var j = i + 1
                val braced = if (lang == Lang.Shell && j < n && text[j] == '{') shellText(text, j + 1, "{", minOf(n, j + LOOK)) else null
                if (braced != null && braced.second.isEmpty()) j = braced.first
                else if (j < n && (text[j] == '{' || text[j] == '(' && lang == Lang.Make)) {
                    val shut = if (text[j] == '{') '}' else ')'
                    while (j < minOf(n, i + LOOK) && text[j] != shut) j++
                    j = minOf(n, j + 1)
                } else if (j < n && isWord(text[j])) while (j < n && isWord(text[j])) j++
                else if (j < n && text[j] in "@#?*!$-") j++
                if (j > i + 1) { out += Token(i, j, Token.Type.Attribute); i = j; continue }
            }
            if (lang.annotation != null && c == lang.annotation && (i == 0 || !text[i - 1].isLetterOrDigit())) {
                var j = i + 1
                val bracket = if (lang == Lang.Rust && j < n && text[j] == '!') j + 1 else j
                if (bracket < n && text[bracket] == '[' && lang == Lang.Rust) {
                    val e = text.indexOf(']', bracket)
                    j = if (e < 0) n else e + 1
                } else while (j < n && (isWord(text[j]) || text[j] == '.')) j++
                if (j > i + 1) { out += Token(i, j, Token.Type.Annotation); i = j; continue }
            }
            if (c.isDigit()) {
                val j = numberEnd(text, i)
                out += Token(i, j, Token.Type.Number)
                i = j
                continue
            }
            if (c.isLetter() || c == '_' || c == '$') {
                var j = i + 1
                val dashed = !lang.names && lang != Lang.Shell
                while (j < n && (isWord(text[j]) || dashed && (text[j] == '-' || text[j] == '.') && j + 1 < n && isWord(text[j + 1]))) j++
                val word = if (j - i <= 40) text.substring(i, j) else ""
                val keyword = if (lang.ignoreCase) word.lowercase() in lang.keywords else word in lang.keywords
                val key = lang.keySign != null && next(text, j) == lang.keySign
                when {
                    key -> out += Token(i, j, Token.Type.Key)
                    keyword -> out += Token(i, j, Token.Type.Keyword)
                    !lang.names -> {}
                    c.isUpperCase() && j - i > 1 && lang != Lang.Sql -> out += Token(i, j, Token.Type.TypeName)
                    j < n && text[j] == '(' -> out += Token(i, j, Token.Type.Function)
                }
                i = j
                continue
            }
            i++
        }
        return out to State(inBlock = inBlock, heredoc = heredoc)
    }

    /**
     * Follows a shell text from [from] on. Quotes inside `$( … )` and `${ … }` open texts of their
     * own, so `"$(cat "$f")"` is one text. Returns where it ended and what is still open there;
     * [until] bounds the look at a stretch that is looked at again when it does not end.
     */
    private fun shellText(s: String, from: Int, open: String, until: Int = s.length): Pair<Int, String> {
        val nest = StringBuilder(open)
        var i = from
        while (i < until) {
            val top = nest.last()
            val c = s[i]
            when {
                c == '\\' -> i++
                c == '$' && i + 1 < s.length && s[i + 1] in "({" && nest.length < 50 -> nest.append(s[++i])
                c == '"' -> if (top == '"') nest.setLength(nest.length - 1) else nest.append('"')
                top == '"' -> {}
                c == '\'' && top == '(' -> s.indexOf('\'', i + 1).let { if (it > 0) i = it }
                c == '(' && top == '(' && nest.length < 50 -> nest.append('(')
                c == ')' && top == '(' || c == '}' && top == '{' -> nest.setLength(nest.length - 1)
            }
            i++
            if (nest.isEmpty()) return minOf(i, s.length) to ""
        }
        return until to nest.toString()
    }

    /** The end of a regular expression starting at the slash [i], or -1 when that slash divides. */
    private fun regexEnd(s: String, i: Int): Int {
        val before = previous(s, i)
        if (before != null && before !in "(,=:[!&|?{};~>") {
            // "return /x/" and "if /x/": a word before a slash is usually a value, these are not.
            val head = s.substring(maxOf(0, i - 12), i).trimEnd()
            if (listOf("return", "typeof", "case", "if", "when", "and", "or").none { head.endsWith(" $it") || head == it }) return -1
        }
        var inClass = false
        var j = i + 1
        while (j < minOf(s.length, i + LOOK)) {
            when (s[j]) {
                '\\' -> j++
                '[' -> inClass = true
                ']' -> inClass = false
                '/' -> if (!inClass) {
                    if (j == i + 1) return -1
                    j++
                    while (j < s.length && s[j].isLetter()) j++
                    return j
                }
            }
            j++
        }
        return -1
    }

    // ---- YAML ----

    private val BLOCK_SCALAR = Regex("""[|>][-+0-9]{0,2}\s*(#.*)?""")

    private fun yaml(text: String, state: State): Pair<List<Token>, State> {
        val n = text.length
        val indent = text.indexOfFirst { it != ' ' }.let { if (it < 0) n else it }
        if (state.scalarIndent >= 0) {
            if (indent == n) return emptyList<Token>() to state
            if (indent > state.scalarIndent) return listOf(Token(indent, n, Token.Type.Str)) to state
        }
        val out = ArrayList<Token>()
        var i = indent
        while (i + 1 < n && text[i] == '-' && text[i + 1] == ' ') { i++; while (i < n && text[i] == ' ') i++ }
        var parent = indent
        val colon = yamlKeyEnd(text, i)
        if (colon >= 0) {
            out += Token(i, colon, Token.Type.Key)
            parent = i
            i = colon + 1
        }
        while (i < n && text[i] == ' ') i++
        if (i < n && text[i] in "|>" && n - i <= LOOK && BLOCK_SCALAR.matchesAt(text, i)) {
            out += Token(i, i + 1, Token.Type.Annotation)
            val hash = text.indexOf('#', i)
            if (hash > 0) out += Token(hash, n, Token.Type.Comment)
            return out to State(scalarIndent = parent)
        }
        val flow = i < n && text[i] in "[{"
        while (i < n) {
            val c = text[i]
            when {
                c == ' ' || flow && c in "[]{},:" -> i++
                c == '#' && (i == 0 || text[i - 1] == ' ') -> { out += Token(i, n, Token.Type.Comment); i = n }
                c == '"' || c == '\'' -> {
                    val stop = closing(text, if (c == '"') DOUBLE else Quote("'", escape = false), i + 1).let { if (it < 0) n else it }
                    out += Token(i, stop, if (flow && next(text, stop) == ':') Token.Type.Key else Token.Type.Str)
                    i = stop
                }
                c in "&*!" -> {
                    var j = i + 1
                    while (j < n && text[j] != ' ' && !(flow && text[j] in ",]}")) j++
                    out += Token(i, j, Token.Type.Annotation)
                    i = j
                }
                else -> {
                    var j = i
                    while (j < n && !(text[j] == '#' && text[j - 1] == ' ') && !(flow && (text[j] in ",[]{}" || text[j] == ':' && (j + 1 == n || text[j + 1] == ' ')))) j++
                    var e = j
                    while (e > i && text[e - 1] == ' ') e--
                    val type = if (flow && j < n && text[j] == ':') Token.Type.Key else if (e - i <= 40) scalarType(text.substring(i, e)) else null
                    if (type != null) out += Token(i, e, type)
                    i = maxOf(j, i + 1)
                }
            }
        }
        return out to State()
    }

    /** Where the `:` of a key starting at [from] is, or -1: a colon followed by a space or the line's end. */
    private fun yamlKeyEnd(s: String, from: Int): Int {
        if (from >= s.length || s[from] in "#[{|>&*!:") return -1
        var j = from
        if (s[from] == '"' || s[from] == '\'') {
            j = closing(s, if (s[from] == '"') DOUBLE else SINGLE, from + 1)
            if (j < 0) return -1
            return if (j < s.length && s[j] == ':' && (j + 1 == s.length || s[j + 1] == ' ')) j else -1
        }
        while (j < minOf(s.length, from + LOOK)) {
            if (s[j] == ':' && (j + 1 == s.length || s[j + 1] == ' ')) return j
            if (s[j] == '#' && s[j - 1] == ' ') return -1
            j++
        }
        return -1
    }

    // ---- INI, .properties, .env, systemd ----

    private fun ini(text: String): List<Token> {
        val n = text.length
        val at = text.indexOfFirst { !it.isWhitespace() }
        if (at < 0) return emptyList()
        if (text[at] in "#;") return listOf(Token(at, n, Token.Type.Comment))
        if (text[at] == '[') return listOf(Token(at, text.indexOf(']', at).let { if (it < 0) n else it + 1 }, Token.Type.TypeName))
        val sign = text.indexOfAny(charArrayOf('=', ':'), at)
        if (sign <= at) return emptyList()
        val out = arrayListOf(Token(at, text.substring(0, sign).trimEnd().length, Token.Type.Key))
        val value = text.substring(sign + 1)
        val start = sign + 1 + (value.length - value.trimStart().length)
        val end = text.trimEnd().length
        if (start < end) {
            val v = text.substring(start, end)
            val type = if (v.length > 1 && v[0] in "\"'" && v.last() == v[0]) Token.Type.Str else scalarType(v)
            if (type != null) out += Token(start, end, type)
        }
        return out
    }

    // ---- CSS, SCSS, Less ----

    private fun css(text: String, lang: Lang, state: State): Pair<List<Token>, State> {
        val out = ArrayList<Token>()
        val n = text.length
        var i = 0
        var inBlock = state.inBlock
        var inValue = false
        fun ident(from: Int): Int { var j = from; while (j < n && (isWord(text[j]) || text[j] == '-')) j++; return j }
        while (i < n) {
            val c = text[i]
            if (inBlock || text.startsWith("/*", i)) {
                val end = text.indexOf("*/", if (inBlock) i else i + 2)
                val stop = if (end < 0) n else end + 2
                out += Token(i, stop, Token.Type.Comment)
                inBlock = end < 0
                i = stop
                continue
            }
            if (lang == Lang.Scss && text.startsWith("//", i) && (i == 0 || text[i - 1] != ':')) { out += Token(i, n, Token.Type.Comment); break }
            when {
                c == '"' || c == '\'' -> {
                    val stop = closing(text, if (c == '"') DOUBLE else SINGLE, i + 1).let { if (it < 0) n else it }
                    out += Token(i, stop, Token.Type.Str)
                    i = stop
                }
                c in ";{}" -> { inValue = false; i++ }
                c == '@' || c == '!' -> {
                    val j = ident(i + 1)
                    if (j > i + 1) out += Token(i, j, if (c == '@') Token.Type.Annotation else Token.Type.Keyword)
                    i = maxOf(j, i + 1)
                }
                c == '#' || c == '.' && i + 1 < n && !text[i + 1].isDigit() -> {
                    val j = ident(i + 1)
                    val hex = c == '#' && inValue && j - i in 4..9
                    if (j > i + 1 && (hex || !inValue)) out += Token(i, j, if (hex) Token.Type.Number else Token.Type.TypeName)
                    i = maxOf(j, i + 1)
                }
                c.isDigit() || c == '.' || c == '-' && i + 1 < n && (text[i + 1].isDigit() || text[i + 1] == '.') -> {
                    var j = i + 1
                    while (j < n && (text[j].isLetterOrDigit() || text[j] == '.' || text[j] == '%')) j++
                    if (j > i + 1 || c.isDigit()) out += Token(i, j, Token.Type.Number)
                    i = j
                }
                isWord(c) || c == '-' || c == '$' -> {
                    val j = ident(i + 1)
                    if (!inValue && next(text, j) == ':' && isDeclaration(text, j)) {
                        out += Token(i, j, Token.Type.Key)
                        inValue = true
                    } else if (j < n && text[j] == '(') out += Token(i, j, Token.Type.Function)
                    else if (c == '$') out += Token(i, j, Token.Type.Attribute)
                    i = j
                }
                else -> i++
            }
        }
        return out to State(inBlock = inBlock)
    }

    /** `color: red;` against `a:hover {` and `a:hover,`: what ends the stretch after the colon tells. */
    private fun isDeclaration(s: String, from: Int): Boolean {
        for (j in from until minOf(s.length, from + LOOK)) if (s[j] in ";{}") return s[j] != '{'
        return !s.endsWith(',')
    }

    // ---- HTML, XML, Vue, PHP ----

    private fun markup(text: String, lang: Lang, given: State): Pair<List<Token>, State> {
        var st = given
        if (!st.markup) {
            // In the middle of a file (a diff): a line that starts with a tag is markup, otherwise code.
            val inner = if (next(text, 0) == '<') null else if (lang == Lang.Php) Lang.PhpCode else if (lang == Lang.Vue) Lang.Script else null
            st = State(markup = true, inBlock = st.inBlock, embedded = inner, embeddedEnd = if (lang == Lang.Php) "?>" else "</script")
        }
        val out = ArrayList<Token>()
        val n = text.length
        var i = 0
        if (n == 0) return out to st
        while (i < n) {
            val embedded = st.embedded
            if (embedded != null) {
                val end = text.indexOf(st.embeddedEnd, i, ignoreCase = true)
                val stop = if (end < 0) n else end
                val (tokens, inner) = tokens(text.substring(i, stop), embedded, st.inner ?: State())
                tokens.forEach { out += Token(it.start + i, it.end + i, it.type) }
                if (end < 0) return out to st.copy(inner = inner)
                val inTag = st.inTag
                i = stop
                if (st.embeddedEnd == "?>") { out += Token(i, i + 2, Token.Type.Annotation); i += 2 }
                st = State(markup = true, inTag = inTag)
                continue
            }
            if (st.inBlock) {
                val end = text.indexOf("-->", i)
                val stop = if (end < 0) n else end + 3
                out += Token(i, stop, Token.Type.Comment)
                if (end >= 0) st = st.copy(inBlock = false)
                i = stop
                continue
            }
            val open = st.quote
            if (open != null) {
                val end = closing(text, open, i)
                val stop = if (end < 0) n else end
                if (stop > i) out += Token(i, stop, Token.Type.Str)
                if (end >= 0) st = st.copy(quote = null)
                i = stop
                continue
            }
            val c = text[i]
            if (lang == Lang.Php && c == '<' && (text.startsWith("<?php", i) || text.startsWith("<?=", i))) {
                val j = i + if (text[i + 2] == '=') 3 else 5
                out += Token(i, j, Token.Type.Annotation)
                st = State(markup = true, inTag = st.inTag, embedded = Lang.PhpCode, embeddedEnd = "?>")
                i = j
                continue
            }
            if (st.inTag) {
                when {
                    c == '>' -> {
                        val next = st.upcoming?.takeIf { i == 0 || text[i - 1] != '/' }
                        st = State(markup = true, embedded = next, embeddedEnd = if (next == Lang.Script) "</script" else "</style")
                        i++
                    }
                    c == '"' || c == '\'' -> {
                        val q = Quote(c.toString(), multiline = true, escape = false)
                        val end = closing(text, q, i + 1)
                        out += Token(i, if (end < 0) n else end, Token.Type.Str)
                        if (end < 0) st = st.copy(quote = q)
                        i = if (end < 0) n else end
                    }
                    isWord(c) || c in ":@#*" -> {
                        var j = i + 1
                        while (j < n && (isWord(text[j]) || text[j] in "-:.@#")) j++
                        out += Token(i, j, Token.Type.Attribute)
                        i = j
                    }
                    else -> i++
                }
                continue
            }
            if (c == '<') {
                when {
                    text.startsWith("<!--", i) -> {
                        // From the content on, so "<!-->" does not close itself.
                        val end = text.indexOf("-->", i + 4)
                        val stop = if (end < 0) n else end + 3
                        out += Token(i, stop, Token.Type.Comment)
                        st = st.copy(inBlock = end < 0)
                        i = stop
                    }
                    text.startsWith("<![CDATA[", i) -> st = st.copy(quote = Quote("<![CDATA[", "]]>", multiline = true, escape = false))
                    else -> {
                        val sign = text.getOrNull(i + 1)
                        val from = if (sign == '/' || sign == '!' || sign == '?') i + 2 else i + 1
                        var j = from
                        while (j < n && (isWord(text[j]) || text[j] in "-:.")) j++
                        if (j > from && text[from].isLetter()) {
                            out += Token(from, j, if (sign == '!' || sign == '?') Token.Type.Annotation else Token.Type.Key)
                            val name = if (j - from <= 6) text.substring(from, j).lowercase() else ""
                            val upcoming = if (sign == '/' || lang == Lang.Xml) null else if (name == "script") Lang.Script else if (name == "style") Lang.Scss else null
                            st = st.copy(inTag = true, upcoming = upcoming)
                            i = j
                        } else i++
                    }
                }
                continue
            }
            if (c == '&') {
                val end = (i + 2..minOf(n - 1, i + 12)).firstOrNull { text[it] == ';' }
                if (end != null && (i + 1 until end).all { isWord(text[it]) || text[it] == '#' }) { out += Token(i, end + 1, Token.Type.Number); i = end + 1; continue }
            }
            i++
        }
        return out to st
    }

    // ---- diff, patch ----

    private fun diff(text: String): List<Token> {
        val type = when {
            text.isEmpty() -> null
            text.startsWith("+++") || text.startsWith("---") || text.startsWith("diff ") || text.startsWith("index ") -> Token.Type.Comment
            text[0] == '+' -> Token.Type.Key
            text[0] == '-' -> Token.Type.Keyword
            text.startsWith("@@") -> Token.Type.Annotation
            else -> null
        }
        return if (type == null) emptyList() else listOf(Token(0, text.length, type))
    }
}
