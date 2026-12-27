// Canonical v0.1 source syntax. See §10 for lexical and contextual restrictions.
grammar ReLangV01;

@header {
package com.relang.spec;
}

// A new line separates statements where a suffix could start a fresh expression.
@parser::members {
    private boolean sameLine() {
        return _input.LT(-1).getLine() == _input.LT(1).getLine();
    }

    // Neither "catch return value" nor old "try await task" can silently split
    // into adjacent statements. The identifier try remains available.
    private boolean startsStatement() {
        if (_input.index() == 0 || !sameLine()) return true;
        if (_input.index() > 1 && _input.LA(-1) == RETURN && _input.LA(-2) == CATCH) return false;
        return !"try".equals(_input.LT(-1).getText())
                || (_input.LA(1) != AWAIT && _input.LA(1) != WAIT && _input.LA(1) != ID);
    }
}

program     : declaration* EOF ;
statements  : statement+ EOF ; // Entry for examples inside a function.
interpolation : expr EOF ; // Body of a braced interpolation, without the delimiters.
declaration : ('private'? (function | typeDecl | sealedDecl | signalDecl | constant))
            | ('import' | 'export') importSpec 'from' path
            ;
importSpec  : '*' ('as' ID)? | importItem (',' importItem)* ;
importItem  : ID ('as' ID)? ;
path        : ID ('.' ID)* ;
constant    : 'const' ID (':' typeRef)? '=' scalar ;
typeDecl    : 'type' ID (('=' typeRef) | (':' path)? fields) ;
sealedDecl  : 'sealed' 'type' ID '=' ID ('|' ID)* ;
signalDecl  : 'signal' ID fields ;
fields      : '{' (field (','? field)* ','?)? '}' ;
field       : ID ':' typeRef ('=' expr)? ;
function    : 'fn' ID '(' (param (',' param)*)? ')' (':' typeRef)? (block | '=' expr) ;
param       : ID ':' typeRef ('=' expr)? ;

typeRef     : productType ('|' productType)* ;
productType : typeAtom ('&' typeAtom)* ;
typeAtom    : ('*' | '!')* (path | '[' typeRef ']' | ('Map' | 'Awaitable') '<' typeRef ',' typeRef '>'
            | '(' typeRef ')') '?'? ;

block       : '{' statement* '}' ;
statement   : {startsStatement()}? (
              ('let' | 'var') binding (':' typeRef)? '=' expr
            | ID '=' expr
            | returnStmt
            | 'for' binding 'in' expr block
            | 'while' expr block
            | 'break' | 'continue'
            | expr)
            ;
binding     : ID | '(' binding ('&' binding)+ ')' | path '{' ID (',' ID)* '}' ;
pattern     : ID ':' typeAtom | 'is' typeAtom | ID | literal
            | '(' pattern ('&' pattern)+ ')' ;
arm         : pattern '->' branch ','? ;
conditionArm: expr '->' branch ','? ;
branch      : block | returnStmt | 'break' | 'continue' | expr ;
returnStmt  : RETURN ({sameLine()}? expr)? ;

// Apply handlers left to right, after the whole prefix expression (§10.2).
expr        : prefixExpr catchClause* ;
prefixExpr  : (AWAIT | WAIT) prefixExpr | coalesce ;
catchClause : CATCH (RETURN | handler | prefixExpr) ;
handler     : '{' ID '->' statement+ '}' ;
coalesce    : disjunction ('??' coalesce)? ;
disjunction : conjunction ('or' conjunction)* ;
conjunction : testExpr ('and' testExpr)* ;
testExpr    : equality ('is' 'not'? typeAtom)? ;
equality    : comparison (('==' | '!=') comparison)* ;
comparison  : range (('<' | '<=' | '>' | '>=') range)* ;
range       : sum (('..' | '..=') sum)? ;
sum         : product (('+' | '+?' | {sameLine()}? ('-' | '-?')) product)* ;
product     : cast (('*' | '/' | '%' | '*?' | '/?' | '%?') cast)* ;
cast        : unary (('as' | 'as?') typeAtom)* ;
unary       : ('-' | '-?' | 'not') unary | postfix ;
postfix     : primary suffix* ;
suffix      : ('.' | '?.') ID
            | {sameLine()}? '(' arguments? ')'
            | {sameLine()}? '[' (expr | sum ('..' | '..=') | ('..' | '..=') sum) ']' '?'?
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
            | namedBraces
            | path '{' (initializer (',' initializer)* ','?)? '}'
            | ID
            | '(' expr ('&' expr)* ')'
            | '[' (expr (',' expr)*)? ']'
            | '{' (entry (',' entry)*)? '}'
            ;
// Resolve the shared one-name form against the receiver or record type (§10).
namedBraces : path '{' ID '}' ;
initializer : ID (':' expr)? ;
entry       : (STRING | '-'? INT) ':' expr ;
literal     : scalar | INTERPOLATED_STRING ;
scalar      : INT | FLOAT | DURATION | BYTES | STRING | 'true' | 'false' | 'none' | 'unit' ;

AWAIT    : 'await' ;
WAIT     : 'wait' ;
CATCH    : 'catch' ;
RETURN   : 'return' ;
// Reject the removed cast spelling before it can become "as" followed by "!T".
REMOVED_CAST : 'as!' ;
fragment DIGITS : [0-9] ('_'? [0-9])* ;
fragment EXP    : [eE] [+-]? DIGITS ;
FLOAT    : DIGITS ('.' DIGITS EXP? | EXP) ;
INT      : DIGITS ;
DURATION : DIGITS ('ms' | 's' | 'm' | 'min' | 'h') ;
BYTES    : 'b"' ('\\' ('x' [a-fA-F0-9] [a-fA-F0-9] | [\\"]) | ~["\\\r\n])* '"' ;
fragment TEXT : '\\' [nrt\\"$] | ~["\\$\r\n] ;
STRING   : '"' TEXT* '"' ;
INTERPOLATED_STRING : '"' TEXT* '$' (TEXT | '$')* '"' ;
ID       : [a-zA-Z_] [a-zA-Z0-9_]* ;
WS       : [ \t\r\n]+ -> skip ;
COMMENT  : '//' ~[\r\n]* -> skip ;
