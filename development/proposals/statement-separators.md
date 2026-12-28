# Statement separators in v0.1

Proposed amendment to [§10.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries),
[§10.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions)
and [ReLangV01.g4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/ReLangV01.g4).
The canonical grammar at this revision allows adjacent statements and lacks a semicolon token.
The implementation decision is to keep semicolons as separators through
[059](../versions/059-source-migration/README.md#acceptance). Rejecting all
semicolons during migration would invalidate this syntax. The canonical
amendment still requires a separate maintainer change.

## Proposed §10.1 wording

After parsing the longest permitted expression, require a line break or a single
`;` between consecutive statements in the same statement list. Compare the last
token of the first statement with the first token of the next. Apply the rule
after a closing brace too. A single trailing `;` is optional and preserves the
value of the final expression. An empty statement is invalid.

This rule leaves declaration boundaries, match arms and expression continuations
unchanged. An `else` belongs to its `if`. The interpreter applies the same rule to
consecutive statements in a script.

## Proposed §10.2 wording

Replace the requirement for a new line after `catch return` with the following rule.

`catch return` takes no value. Separate any following statement from it with
a line break or `;`. This is a target rule for [028](../versions/028-catch-return/README.md).

## Proposed grammar

Reuse `sameLine()` and keep the existing `statement` rule and its contextual checks.
Apply the separator to each list so it cannot split an expression or consume a
delimiter belonging to another construct.

```antlr
separator   : ';' | {!sameLine()}? ;
statements  : statement (separator statement)* ';'? EOF ;
block       : '{' (statement (separator statement)* ';'?)? '}' ;
handler     : '{' ID '->' statement (separator statement)* ';'? '}' ;
lambda      : '{' (lambdaParam (',' lambdaParam)* '->')?
              statement (separator statement)* ';'? '}' ;
```

## Acceptance cases

| Source inside a function | Expected |
| --- | --- |
| `let x = 1 x` | Reject at `x` after the literal |
| `let x = 1; x;` | Return 1 |
| `while false {} 42` | Reject at `42` |
| `while false {}; 42` | Return 42 |
| `1 -2` | One subtraction |
| `1; -2` or a line break before `-2` | Two expressions |
| `a catch return; b` or a line break before `b` | Two statements |
| `a catch return b` | Reject at `b` |
| `1;; 2` | Reject the empty statement |

Check the same boundaries in handlers and lambdas. Retain the existing tests for
line breaks before calls, indexing, subtraction and return operands. Check the
canonical examples for adjacent statements before adopting the amendment.
