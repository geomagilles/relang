# Strings and bytes

## Text and concatenation

Use double quotes for a `String`. The `+` operator joins two strings.
Interpolate a non-string value to include its printed representation.

<code-block lang="text" src="../examples/strings/concatenate.re"/>

`"tea" + 3` produces `RL2006`. Use `"tea $count"` or supply another
string on the right. Strings support `\n` for a line feed, `\r` for a
carriage return, `\t` for a tab, `\"` for a quotation mark, `\\` for
one backslash and `\$` for a literal dollar sign.

## String interpolation

Use `$name` to insert a variable into a string. Use `${expression}` for a calculation
or to mark where a name ends. For example, `"${n}x"` appends the letter `x` to the
value of `n`, while `"$nx"` looks up a variable named `nx`.

<code-block lang="text" src="../examples/strings/interpolate.re"/>

Keep quoted strings on one line. Replace physical line breaks with `\n` or `\r\n`.
Escape a dollar with
`\$` to write a literal dollar sign or to write a price such as `"\$10"`.

<code-block lang="text" src="../examples/strings/dollar.re"/>

Each expression runs once, from left to right. If one suspends, execution
continues with the part of the string already built. Braces inside an expression
must balance. To use quoted text inside a calculation, bind it to a variable first.

<code-block lang="text" src="../examples/strings/conditional.re"/>

Every unescaped dollar must introduce a name or a complete expression.
The checker reports `RL2014` for a stray dollar, empty braces, an incomplete
expression, extra tokens or a nested escaped quote.

<code-block lang="text" src="../examples/strings/invalid-expression.re"/>

## Interpolation across a wait

The worker receives two echo requests in succession. The first reply
becomes part of the text before the second request starts. A restart
keeps the prefix. Each expression runs once.

<code-block lang="text" src="../examples/strings/saved-prefix.re"/>

A block inside an interpolation still belongs to the surrounding function.
A `return` there exits the function before later substitutions run.

## Byte literals

Use a byte literal for binary data. The [step compiler](reference-step.md)
provides `bodySize` to count the bytes. Keep a byte literal on one line.
Write `\x` followed by exactly two hexadecimal
digits for a byte, `\\` for a backslash and `\"` for a quote. Use `\x0a` for
a line feed. Dollar signs in byte literals are ordinary bytes. Escapes are
decoded once. In this example, the backslash from
`\x5c` and the following three characters remain four separate bytes.

<code-block lang="text" src="../examples/strings/bytes.re"/>

A malformed byte escape is a syntax error. Use `b"\x41"` for the
single byte 65. The following spelling fails because `G` is not a
hexadecimal digit.

<code-block lang="text" src="../examples/strings/malformed-byte.re"/>

The prefix matters. In `b"$n"` the dollar sign and the letter are two
literal bytes regardless of the value of `n`.

<code-block lang="text" src="../examples/strings/byte-count.re"/>
