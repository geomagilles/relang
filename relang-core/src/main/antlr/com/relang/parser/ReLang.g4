grammar ReLang;

@header {
package com.relang.parser;
}

// Parser Rules
source
    : typeDecl* (function | command)* EOF
    ;

interpolation : expr EOF ;

typeDecl
    : 'sealed' ID                                              # DeclSealed
    | ('type' | 'signal') ID (':' ID)? '{' (fieldDecl (',' fieldDecl)* ','?)? '}'  # DeclType
    ;

fieldDecl
    : ID ':' typeRef
    ;

function
    : 'fn' ID '(' typedParameters? ')' (':' typeRef)? block           # FunctionBlock
    | 'fn' ID '(' typedParameters? ')' (':' typeRef)? '=' expr ';'?   # FunctionExpr
    ;

typedParameters
    : typedParam (',' typedParam)*
    ;

typedParam
    : ID (':' typeRef)? ('=' expr)?
    ;

typeRef
    : '[' typeRef ']'                                         # TypeRefList
    | typeRefAtom '&' typeRefAtom ('&' typeRefAtom)*           # TypeRefProduct
    | typeRefAtom '|' typeRefAtom ('|' typeRefAtom)*           # TypeRefUnion
    | typeRefAtom                                               # TypeRefSimple
    ;

typeRefAtom
    : '*'? ID '?'?
    ;

command
    : statement
    ;

statement
    : 'let' ID (':' typeRef)? '=' expr ';'?                    # StatementLet
    | assignment ';'?                                            # StatementAssignment
    | 'if' '(' expr ')' block ('else' block)?                   # StatementIf
    | 'if' expr block ('else' block)?                            # StatementIfNoParens
    | 'while' '(' expr ')' block                                # StatementWhile
    | 'while' expr block                                         # StatementWhileNoParens
    | 'for' ID 'in' expr '..' expr block                        # StatementForRange
    | 'for' ID 'in' expr '..=' expr block                       # StatementForRangeInclusive
    | 'return' expr ';'?                                         # StatementReturn
    | 'break' ';'?                                               # StatementBreak
    | 'continue' ';'?                                            # StatementContinue
    | 'checkpoint' ';'?                                          # StatementCheckpoint
    | expr ';'?                                                  # StatementExpr
    ;

block
    : '{' statement* '}'
    ;

assignment
    : ID '=' expr
    ;

expr
    : 'await' expr                                               # ExprAwait
    | 'not' expr                                                 # ExprNot
    | '-' expr                                                   # ExprNegate
    | receiver=expr '.' method=ID '{' (item=ID '->')? predicate=expr '}'   # ExprTraversal
    | '[' (expr (',' expr)* ','?)? ']'                           # ExprList
    | expr '.' ID '(' ')'                                      # ExprHandleMethod
    | expr '!'                                                  # ExprPropagate
    | 'receive' '<' ID '>' '(' ')'                              # ExprReceive
    | expr '.' ID                                                # ExprFieldAccess
    | expr 'as' typeRefAtom                                     # ExprCast
    | left=expr op=('*'|'/'|'%') right=expr                     # ExprBinary
    | left=expr op=('+'|'-') right=expr                          # ExprBinary
    | left=expr op=('<'|'<='|'>'|'>='|'=='|'!=') right=expr     # ExprBinary
    | left=expr 'and' right=expr                                 # ExprAnd
    | left=expr 'or' right=expr                                  # ExprOr
    | left=expr '&' right=expr                                   # ExprProduct
    | 'if' expr block 'else' block                               # ExprIfElse
    | 'match' expr '{' matchArm (',' matchArm)* ','? '}'         # ExprMatchSubject
    | 'match' '{' matchArm (',' matchArm)* ','? '}'              # ExprMatchSubjectless
    | ID '(' callArguments? ')'                                   # ExprCall
    | ID '{' fieldInit (',' fieldInit)* ','? '}'                 # ExprConstruct
    | ID                                                          # ExprId
    | INT                                                         # ExprInt
    | FLOAT                                                       # ExprFloat
    | STRING                                                      # ExprString
    | 'true'                                                      # ExprTrue
    | 'false'                                                     # ExprFalse
    | 'none'                                                      # ExprNone
    | 'unit'                                                      # ExprUnit
    | DURATION                                                      # ExprDuration
    | BYTES_LITERAL                                                 # ExprBytes
    | '(' expr ')'                                                # ExprParen
    ;

matchArm
    : matchPattern '->' matchBody
    ;

matchPattern
    : '_'                                                         # PatternWildcard
    | 'none'                                                      # PatternNone
    | expr                                                        # PatternExpr
    ;

matchBody
    : block
    | expr
    ;

callArguments
    : callArg (',' callArg)*
    ;

callArg
    : ID ':' expr                                                 # CallArgNamed
    | expr                                                        # CallArgPositional
    ;

fieldInit
    : ID ':' expr
    ;

// Lexer Rules
REMOVED_CAST : 'as!' ;
fragment DIGITS : [0-9] ('_'? [0-9])* ;
fragment EXP : [eE] [+-]? DIGITS ;
FLOAT : DIGITS ('.' DIGITS EXP? | EXP) ;
DURATION : DIGITS ('ms' | 's' | 'm' | 'min' | 'h') ;
BYTES_LITERAL : 'b"' (BYTES_ESC | ~["\\\r\n])* '"' ;
fragment BYTES_ESC : '\\' [\\"] | '\\x' [0-9a-fA-F] [0-9a-fA-F] ;
// Keep an invalid bytes literal from becoming a read of b and an ordinary string.
INVALID_BYTES : 'b"' ('\\' . | ~["\\])* '"' ;
INT : DIGITS ;
STRING : '"' (ESC | ~["\\\r\n])* '"' ;
fragment ESC : '\\' [nrt\\"$] ;
ID    : [a-zA-Z_] [a-zA-Z0-9_]* ;
WS    : [ \t\r\n]+ -> skip ;
LINE_COMMENT : '//' ~[\r\n]* -> skip ;
