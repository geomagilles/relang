grammar ReLang;

@header {
package com.relang.parser;
}

@lexer::members {
    // .re scripts retain identifiers that only have meaning in a module.
    public boolean module;
}

@parser::members {
    private boolean sameLine(int left, int right) {
        var start = _input.LT(left);
        var next = _input.LT(right);
        if (start.getLine() == next.getLine()) return true;
        // A folded namespace reference may itself span lines. Check the gap after the final member.
        return start.getType() == ID && start.getText().contains(".")
                && !start.getInputStream().getText(org.antlr.v4.runtime.misc.Interval.of(
                        start.getStopIndex() + 1, next.getStartIndex() - 1)).contains("\n");
    }

    static final String UNGROUPED_CAST = "A postfix operation after a cast requires parentheses.";
    static final String UNGROUPED_PRODUCT = "Enclose product values in parentheses.";
    static final String CATCH_RETURN_VALUE = "'catch return' takes no value.";
    static final String PREFIX_MEMBER = "Use wait and await as prefixes.";
    static final String TRY_PREFIX = "The try prefix is no longer supported.";
    static final String MISSING_SEPARATOR = "Expected a newline or ';' between statements.";
    static final String CONSTRUCTOR_BRACE = "Unexpected '{' after a name. Record constructors take parentheses.";

    private boolean afterCatchReturn() {
        return _input.LT(-2) != null && "catch".equals(_input.LT(-2).getText())
                && "return".equals(_input.LT(-1).getText());
    }

    private boolean startsReplacement() {
        var atn = getATN();
        return sameLine(-1, 1) && atn.nextTokens(atn.ruleToStartState[RULE_expr]).contains(_input.LA(1))
                && !(_input.LA(1) == ID
                && atn.nextTokens(atn.ruleToStartState[RULE_assignmentOperator]).contains(_input.LA(2)));
    }

    // Check only after prediction has selected a new statement. A call or subtraction
    // on the same line still belongs to the preceding expression.
    private void checkSeparator(ParserRuleContext previous) {
        // An expression-bodied declaration can also end in catch return.
        var last = _input.LT(-1);
        if (last == null || getNumberOfSyntaxErrors() != 0 || !sameLine(-1, 1)) return;
        if (afterCatchReturn() && startsReplacement()) {
            notifyErrorListeners(CATCH_RETURN_VALUE);
        } else if ("try".equals(last.getText()) && (_input.LA(1) == ID
                || "await".equals(_input.LT(1).getText()) || "wait".equals(_input.LT(1).getText()))) {
            notifyErrorListeners(_input.LA(1) == ID ? MISSING_SEPARATOR : TRY_PREFIX);
        } else if (afterCatchReturn() || previous != null && previous.stop == last && !";".equals(last.getText())) {
            // An unquoted label cannot start an object entry. A separator would
            // still leave invalid constructor syntax, so report the opening brace.
            if (_input.LA(-1) == ID && "{".equals(_input.LT(1).getText())
                    && _input.LA(2) == ID && ":".equals(_input.LT(3).getText())) {
                notifyErrorListeners(CONSTRUCTOR_BRACE);
            } else notifyErrorListeners(MISSING_SEPARATOR);
        }
    }

    static final java.util.Set<String> LIST_TRAVERSALS = java.util.Set.of("any", "all", "find", "filter", "map", "reduce", "sortedBy");

    private boolean allowsTraversal() {
        var method = _input.LT(2).getText();
        if (!LIST_TRAVERSALS.contains(method)) return false;
        if ("(".equals(_input.LT(3).getText())) return method.equals("reduce") && sameLine(2, 3);
        if (!"{".equals(_input.LT(3).getText()) || allowsTrailingLambda()) return true;
        // A field can share a traversal name. In an ungrouped header, a
        // top-level jump followed by a separate empty object belongs to the
        // control block. Explicit lambda parameters and list literals are
        // unambiguous. Nested jumps and catch return do not end the block.
        var receiver = _ctx instanceof ExprTraversalContext t ? t.receiver : _ctx;
        if (receiver instanceof ExprListContext) return true;
        boolean jumps = false;
        int depth = 1;
        for (int i = 4; _input.LA(i) != Token.EOF; i++) {
            switch (_input.LT(i).getText()) {
                case "->" -> { if (depth == 1) return true; }
                case "return", "break", "continue" -> {
                    if (depth == 1 && !"catch".equals(_input.LT(i - 1).getText())) jumps = true;
                }
                case "{" -> depth++;
                case "}" -> {
                    if (--depth == 0) {
                        return !jumps || sameLine(i, i + 1) || !"{".equals(_input.LT(i + 1).getText())
                                || !"}".equals(_input.LT(i + 2).getText())
                                || "else".equals(_input.LT(i + 3).getText());
                    }
                }
            }
        }
        return true;
    }

    // In a control header the block after the last operand belongs to the statement.
    // Stop at delimiters so nested arguments and grouped expressions keep their lambdas.
    private boolean allowsTrailingLambda() {
        // A folded path can still be a local traversal until ModuleLinker resolves shadowing.
        // Let the first parse recognize its predicate before the control body.
        if (_input.LA(1) == ID) {
            var name = _input.LT(1).getText();
            int dot = name.lastIndexOf('.');
            if (dot >= 0) {
                var method = name.substring(dot + 1);
                var next = _input.LT(2).getText();
                if (method.equals("reduce") && "(".equals(next)
                        || LIST_TRAVERSALS.contains(method) && "{".equals(next)) return true;
            }
        }
        for (var parent = _ctx.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof StatementIfNoParensContext || parent instanceof StatementWhileNoParensContext
                    || parent instanceof StatementForListContext || parent instanceof StatementForRangeContext
                    || parent instanceof StatementForRangeInclusiveContext || parent instanceof ExprIfElseContext
                    || parent instanceof ExprMatchSubjectContext) return false;
            if (!(parent instanceof ExprAndContext || parent instanceof ExprOrContext
                    || parent instanceof ExprCatchContext || parent instanceof ExprCoalesceContext || parent instanceof ExprBinaryContext || parent instanceof ExprNotContext
                    || parent instanceof ExprAwaitContext || parent instanceof ExprNegateContext)) return true;
        }
        return true;
    }

    static final String UNGROUPED_WAIT = "Group this wait expression in parentheses.";
    static final String UNGROUPED_AWAIT = "Group this await expression in parentheses.";

    // ANTLR accepts prefix alternatives even on the right of a tighter
    // operator. The language permits wait and await there only in a grouped operand.
    private void checkAwaitOperand(ExprContext expression) {
        if (expression instanceof ExprAwaitContext && expression.getParent() instanceof ExprContext parent
                && (parent instanceof ExprBinaryContext || parent instanceof ExprAndContext
                || parent instanceof ExprOrContext || parent instanceof ExprCoalesceContext
                || parent instanceof ExprNotContext || parent instanceof ExprNegateContext)) {
            notifyErrorListeners(expression.start, "wait".equals(expression.start.getText()) ? UNGROUPED_WAIT : UNGROUPED_AWAIT, null);
        }
    }

    static final String UNGROUPED_CATCH = "Group the catch expression before this operator.";
    static final String UNGROUPED_TEST = "A type test needs parentheses before this operator.";

    // testExpr permits one type test, after equality. Left-recursive operators are
    // folded into a single expression call, so check the spine built by this call.
    private void checkTestOperand(ExprContext expression) {
        while (expression.getChild(0) instanceof ExprContext left) {
            if (left instanceof ExprCatchContext && !(expression instanceof ExprCatchContext
                    || expression instanceof ExprProductContext)
                    && expression.getChild(1) instanceof org.antlr.v4.runtime.tree.TerminalNode operator) {
                notifyErrorListeners(operator.getSymbol(), UNGROUPED_CATCH, null);
                return;
            }
            if (left instanceof ExprIsContext && !(expression instanceof ExprAndContext
                    || expression instanceof ExprOrContext || expression instanceof ExprCoalesceContext
                    || expression instanceof ExprCatchContext || expression instanceof ExprProductContext)
                    && expression.getChild(1) instanceof org.antlr.v4.runtime.tree.TerminalNode operator) {
                notifyErrorListeners(operator.getSymbol(), UNGROUPED_TEST, null);
                return;
            }
            expression = left;
        }
    }

    static final String TRAILING_LIST_COMMA = "A list literal cannot end with a comma.";
    static final String UNGROUPED_BOUND = "Group this range or slice bound in parentheses.";

    private void checkBound(ExprContext bound) {
        if (bound instanceof ExprCatchContext || bound instanceof ExprCoalesceContext || bound instanceof ExprAndContext
                || bound instanceof ExprOrContext || bound instanceof ExprIsContext || bound instanceof ExprAwaitContext
                || bound instanceof ExprBinaryContext binary
                && java.util.Set.of("<", ">", "<=", ">=", "==", "!=").contains(binary.op.getText())) {
            notifyErrorListeners(bound.start, UNGROUPED_BOUND, null);
        }
    }

    private boolean binarySign() {
        return !_input.LT(1).getText().startsWith("-") || sameLine(-1, 1);
    }

    // Keep Int and parse available as identifiers, including in namespace imports.
    private boolean intParseCall() {
        return "Int".equals(_input.LT(1).getText()) && "parse".equals(_input.LT(3).getText())
                && sameLine(3, 4);
    }

    // A same-line if must supply a value. Do not recover it as a new statement after a bare return.
    private boolean bareReturn() {
        return !"if".equals(_input.LT(1).getText()) || !sameLine(-1, 1);
    }
}

// Parser Rules
source returns [boolean module]
    : (typeDecl | function | constant | directive
      | {checkSeparator($last.ctx);} last=command)* EOF
    ;

directive
    : (IMPORT | EXPORT) ('*' ('as' namespace=ID)? | importItem (',' importItem)*) FROM modulePath
    ;

importItem : name=ID ('as' alias=ID)? ;
modulePath : ID ('.' ID)* ;

interpolation : expr EOF ;

constant
    : PRIVATE? CONST ID (':' typeRef)? '=' expr ';'?
    ;

typeDecl
    : PRIVATE? 'type' ID '=' typeRef ';'?                            # DeclAlias
    | PRIVATE? kind=('type' | 'signal') ID '{' (fieldDecl (','? fieldDecl)* ','?)? '}'  # DeclType
    ;

fieldDecl
    : ID ':' typeRef ('=' expr)?
    ;

function
    : PRIVATE? 'fn' ID '(' typedParameters? ')' (':' typeRef)? block           # FunctionBlock
    | PRIVATE? 'fn' ID '(' typedParameters? ')' (':' typeRef)? '=' expr ';'?   # FunctionExpr
    ;

typedParameters
    : typedParam (',' typedParam)*
    ;

typedParam
    : ID (':' typeRef)? ('=' expr)?
    ;

typeRef : productType ('|' productType)* ;
productType : typeRefAtom ('&' typeRefAtom)* ;
typeRefAtom : ('*'|'!')* (ID | mapType | awaitableType | '[' typeRef ']' | '(' typeRef ')') '?'? ;
// Parse incorrect arities too so the checker can point to the whole annotation.
awaitableType : 'Awaitable' ('<' (typeRef (',' typeRef)*)? '>')? ;
mapType : 'Map' '<' typeRef ',' typeRef '>' ;

entry : key=objectKey ':' expr ;
objectKey : STRING | '-'? INT ;

binding : ID | productBinding | recordBinding ;
recordBinding : '{' fields+=ID (',' fields+=ID)* '}' ;
productBinding : '(' binding ('&' binding)+ ')' ;

command
    // A removed declaration must not split into an identifier expression and a type.
    : {!("sealed".equals(_input.LT(1).getText()) && "type".equals(_input.LT(2).getText()))}? statement
    ;

statement
    : ('let' | 'var') (ID | productBinding | recordBinding) (':' typeRef)? '=' expr ';'?          # StatementLet
    | assignment ';'?                                            # StatementAssignment
    | expr ';'?                                                  # StatementExpr
    | 'if' '(' expr ')' block ('else' block)? ';'?              # StatementIf
    | 'if' expr block ('else' block)? ';'?                       # StatementIfNoParens
    | 'while' '(' expr ')' block ';'?                           # StatementWhile
    | 'while' expr block ';'?                                    # StatementWhileNoParens
    | 'for' ID 'in' lo=expr '..' hi=expr {checkBound($lo.ctx); checkBound($hi.ctx);} block ';'?                   # StatementForRange
    | 'for' ID 'in' lo=expr '..=' hi=expr {checkBound($lo.ctx); checkBound($hi.ctx);} block ';'?                  # StatementForRangeInclusive
    | 'for' (ID | productBinding | recordBinding) 'in' expr block ';'?                             # StatementForList
    | 'return' ({sameLine(-1, 1)}? expr | {bareReturn()}?) ';'?  # StatementReturn
    | 'break' ';'?                                               # StatementBreak
    | 'continue' ';'?                                            # StatementContinue
    ;

block
    : '{' ({checkSeparator($last.ctx);} last=statement)* '}'
    ;

// Prefer ending the clause. Consume a misplaced value only when the
// enclosing construct cannot continue, so prediction can keep the call,
// condition or match arm intact and report the value at its own span.
catchReturnEnd
    : ({startsReplacement()}? bad=expr {notifyErrorListeners($bad.start, CATCH_RETURN_VALUE, null);})??
    ;
    catch [NoViableAltException e] {
        // This optional recovery rule consumes nothing on a new line.
        // Leave the token for the enclosing rule to report its expected delimiters.
    }

catchHandler
    : '{' ID '->' last=statement ({checkSeparator($last.ctx);} last=statement)* '}'
    ;

assignment
    : ID assignmentOperator expr
    ;

assignmentOperator
    : '=' | '+=' | '-=' | '*=' | '/=' | '%='
    ;

// Consume the obsolete call so recovery cannot parse its closing parenthesis
// as another malformed statement.
prefixMember
    : name=('wait'|'await') {notifyErrorListeners($name, PREFIX_MEMBER, null);} ('(' (expr (',' expr)*)? ')')?
    ;

expr
@after {checkTestOperand($ctx); checkAwaitOperand($ctx);}
    : receiver=expr {allowsTraversal()}?
        op=('.'|'?.') method=ID ('(' initial=expr ')')? trailingLambda # ExprTraversal
    | '{' (entry (',' entry)*)? '}'                              # ExprObject
    | '[' (expr (',' expr)* (comma=',' {notifyErrorListeners($comma, TRAILING_LIST_COMMA, null);})?)? ']'
                                                                # ExprList
    | receiver=expr {sameLine(-1, 1)}? op=('['|'?[')
        (lower=expr (range=('..'|'..=') upper=expr?)?
        | range=('..'|'..=') upper=expr) ']'
        {if ($range != null) {checkBound($lower.ctx); checkBound($upper.ctx);}} # ExprIndex
    | receiver=expr {sameLine(2, 3)}? op=('.'|'?.') method=ID
        '(' value=expr ')'               # ExprAppend
    | receiver=expr {sameLine(2, 3)}? op=('.'|'?.') method=ID
        '(' key=expr ',' value=expr ')'  # ExprPut
    | expr {sameLine(2, 3)}? op=('.'|'?.') ID '(' ')'                       # ExprHandleMethod
    | expr '!'                                                  # ExprUnwrap
    | 'receive' '<' ID '>' '(' ')'                              # ExprReceive
    | expr op=('.'|'?.') (ID | prefixMember)                      # ExprFieldAccess
    | 'not' expr                                                 # ExprNot
    | ('-'|'-?') expr                                            # ExprNegate
    | expr op=('as'|'as?') typeRefAtom
        {if ("!".equals(_input.LT(1).getText()) || ".".equals(_input.LT(1).getText())
                || "?.".equals(_input.LT(1).getText())
                || sameLine(-1, 1) && ("[".equals(_input.LT(1).getText()) || "?[".equals(_input.LT(1).getText())))
            notifyErrorListeners(UNGROUPED_CAST);}              # ExprCast
    | left=expr op=('*'|'/'|'%'|'*?'|'/?'|'%?') right=expr      # ExprBinary
    | left=expr {binarySign()}? op=('+'|'-'|'+?'|'-?') right=expr # ExprBinary
    | left=expr op=('<'|'<='|'>'|'>=') right=expr               # ExprBinary
    | left=expr op=('=='|'!=') right=expr                        # ExprBinary
    | expr 'is' negated='not'? typeRefAtom                       # ExprIs
    | left=expr 'and' right=expr                                 # ExprAnd
    | left=expr 'or' right=expr                                  # ExprOr
    | <assoc=right> left=expr '??' right=expr                     # ExprCoalesce
    | op=('wait'|'await') expr                                   # ExprAwait
    | left=expr op='catch' right=expr                            # ExprCatch
    | left=expr op='catch' (propagate='return' catchReturnEnd | handler=catchHandler) # ExprCatch
    | left=expr {!(_ctx.getParent() instanceof MatchPatternContext)}? amp='&' right=expr
        {if (!($ctx.getParent() instanceof ExprParenContext))
            notifyErrorListeners($amp, UNGROUPED_PRODUCT, null);} # ExprProduct
    | 'if' expr block 'else' block                               # ExprIfElse
    | 'match' expr '{' matchArm[false]+ '}'         # ExprMatchSubject
    | 'match' '{' matchArm[true]+ '}'              # ExprMatchSubjectless
    | {intParseCall()}? ID '.' ID '(' callArguments? ')'         # ExprIntParse
    | {_input.LA(1) == SPAWN ? sameLine(2, 3) : sameLine(1, 2)}?
      SPAWN? ID '(' callArguments? ')'                            # ExprCall
    | {allowsTrailingLambda()}? ID ({sameLine(-1, 1)}? '(' callArguments? ')')? trailingLambda # ExprTrailingLambda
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

matchArm[boolean subjectless]
    : matchPattern[$subjectless] '->' matchBody ','?
    ;

matchPattern[boolean subjectless]
    : '_'                                                         # PatternWildcard
    | {!$subjectless}? 'none'                                    # PatternNone
    | {!$subjectless}? 'is' typeRefAtom                          # PatternIs
    | {!$subjectless}? ID (':' typeRefAtom)?                     # PatternBinding
    | {!$subjectless}? '(' matchPattern[false] ('&' matchPattern[false])+ ')' # PatternProduct
    | expr                                                        # PatternExpr
    ;

matchBody
    : block
    | {"return".equals(_input.LT(1).getText()) || "break".equals(_input.LT(1).getText())
        || "continue".equals(_input.LT(1).getText())}? statement
    | expr
    ;

callArguments
    : callArg (',' callArg)*
    ;

callArg
    : ID ':' expr                                                 # CallArgNamed
    | expr                                                        # CallArgPositional
    ;

trailingLambda
    : '{' (lambdaParameter (',' lambdaParameter)* '->')? last=statement ({checkSeparator($last.ctx);} last=statement)* '}'
    ;

lambdaParameter
    : ID (':' typeRef)?
    ;

// Lexer Rules
PRIVATE : 'private' {module}? ;
CONST : 'const' {module}? ;
IMPORT : 'import' {module}? ;
EXPORT : 'export' {module}? ;
FROM : 'from' {module}? ;
SPAWN : 'spawn' ;
MODULE_RESERVED : ('is' | 'Map') {module}? ;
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
