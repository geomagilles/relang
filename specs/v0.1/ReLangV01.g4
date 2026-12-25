// Canonical v0.1 source syntax. See §10 for lexical and contextual restrictions.
grammar ReLangV01;

@header {
package com.relang.spec;
}

program     : declaration* EOF ;
statements  : statement+ EOF ; // Entry for examples inside a function.
declaration : ('private'? (function | typeDecl | sealedDecl | signalDecl | constant))
            | ('import' | 'export') importSpec 'from' path
            ;
importSpec  : '*' ('as' ID)? | importItem (',' importItem)* ;
importItem  : ID ('as' ID)? ;
path        : ID ('.' ID)* ;
constant    : 'const' ID (':' typeRef)? '=' literal ;
typeDecl    : 'type' ID (('=' typeRef) | (':' path)? fields) ;
sealedDecl  : 'sealed' 'type' ID '=' ID ('|' ID)* ;
signalDecl  : 'signal' ID fields ;
fields      : '{' (field (','? field)* ','?)? '}' ;
field       : ID ':' typeRef ('=' expr)? ;
function    : 'fn' ID '(' (param (',' param)*)? ')' (':' typeRef)? (block | '=' expr) ;
param       : ID ':' typeRef ('=' expr)? ;

typeRef     : productType ('|' productType)* ;
productType : typeAtom ('&' typeAtom)* ;
typeAtom    : '*'* (path | '[' typeRef ']' | 'Map' '<' typeRef ',' typeRef '>'
            | '(' typeRef ')') '?'? ;

block       : '{' statement* '}' ;
statement   : 'let' binding (':' typeRef)? '=' expr
            | ID '=' expr
            | 'return' expr?
            | 'for' binding 'in' expr block
            | 'while' expr block
            | 'break' | 'continue'
            | expr
            ;
binding     : ID | '(' binding ('&' binding)+ ')' | path '{' ID (',' ID)* '}' ;
pattern     : ID ':' typeAtom | 'is' typeAtom | ID | literal
            | '(' pattern ('&' pattern)+ ')' ;
arm         : pattern '->' branch ','? ;
conditionArm: expr '->' branch ','? ;
branch      : block | 'return' expr? | 'break' | 'continue' | expr ;

// A final top-level unwrap on the operand of await applies to the result (§6.2).
expr        : 'await' expr | coalesce ;
coalesce    : disjunction ('??' coalesce)? ;
disjunction : conjunction ('or' conjunction)* ;
conjunction : testExpr ('and' testExpr)* ;
testExpr    : equality ('is' 'not'? typeAtom)? ;
equality    : comparison (('==' | '!=') comparison)* ;
comparison  : range (('<' | '<=' | '>' | '>=') range)* ;
range       : sum (('..' | '..=') sum)? ;
sum         : product (('+' | '-') product)* ;
product     : cast (('*' | '/' | '%') cast)* ;
cast        : unary (('as' | 'as!' | 'as?') typeAtom)* ;
unary       : ('-' | 'not') unary | postfix ;
postfix     : primary suffix* ;
suffix      : ('.' | '?.') ID
            | '(' arguments? ')'
            | '[' (expr | sum ('..' | '..=') | ('..' | '..=') sum) ']' '?'?
            | lambda | '!'
            ;
arguments   : argument (',' argument)* ;
argument    : (ID ':')? (expr | lambda) ;
lambda      : '{' (lambdaParam (',' lambdaParam)* '->')? statement+ '}' ;
lambdaParam : ID (':' typeRef)? ;
primary     : literal
            | 'spawn' path '(' arguments? ')'
            | 'receive' '<' path '>' '(' ')'
            | 'if' expr block ('else' block)?
            | 'match' (expr '{' arm+ '}' | '{' conditionArm+ '}')
            | path '{' (initializer (',' initializer)* ','?)? '}'
            | ID
            | '(' expr ('&' expr)* ')'
            | '[' (expr (',' expr)*)? ']'
            | '{' (entry (',' entry)*)? '}'
            ;
initializer : ID (':' expr)? ;
entry       : (STRING | '-'? INT) ':' expr ;
literal     : INT | FLOAT | DURATION | BYTES | STRING | 'true' | 'false' | 'none' | 'unit' ;

fragment DIGITS : [0-9] ('_'? [0-9])* ;
fragment EXP    : [eE] [+-]? DIGITS ;
FLOAT    : DIGITS ('.' DIGITS EXP? | EXP) ;
INT      : DIGITS ;
DURATION : DIGITS ('ms' | 's' | 'm' | 'min' | 'h') ;
BYTES    : 'b"' ('\\' ('x' [a-fA-F0-9] [a-fA-F0-9] | [\\"]) | ~["\\\r\n])* '"' ;
STRING   : '"' ('\\' [nrt\\"$] | ~["\\\r\n])* '"' ;
ID       : [a-zA-Z_] [a-zA-Z0-9_]* ;
WS       : [ \t\r\n]+ -> skip ;
COMMENT  : '//' ~[\r\n]* -> skip ;
