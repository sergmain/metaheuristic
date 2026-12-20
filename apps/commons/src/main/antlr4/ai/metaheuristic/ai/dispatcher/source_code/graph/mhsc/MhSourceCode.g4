grammar MhSourceCode;

// =====================================================================
// Parser Rules
// =====================================================================

compilationUnit
    : sourceDecl EOF
    ;

// --- Source declaration ---
sourceDecl
    : 'source' STRING sourceOptions? '{' sourceBody '}'
    ;

sourceOptions
    : '(' sourceOption (',' sourceOption)* ')'
    ;

sourceOption
    : 'strict'
    | 'clean'
    | 'instances' '=' INT
    | 'ac' '=' STRING
    | 'type' '=' STRING
    | 'description' '=' STRING
    ;

sourceBody
    : sourceElement*
    ;

sourceElement
    : defDecl
    | variablesBlock
    | metasBlock
    | processDecl
    | templateDecl
    | groupDecl
    | forLoop
    | successorsBlock
    ;

// --- Successors (DSL v4, 078): the source code started after an ExecContext finished with an outcome ---
// successors { on "VERIFIED" -> "nrvv-whole-line-1.0"   on "UNRESOLVED" -> "nrvv-requirement-repair-1.0" by person }
successorsBlock
    : 'successors' '{' successorDecl* '}'
    ;

successorDecl
    : 'on' STRING '->' STRING ('by' 'person')?
    ;

// --- Source-level constant definitions ---
// def func_version = "1.0.4"
// Referenced via ${func_version} in idRef positions
defDecl
    : 'def' ID '=' (STRING | ID)
    ;

// --- Variables block ---
variablesBlock
    : 'variables' '{' variablesElement* '}'
    ;

variablesElement
    : '<-' varDefList
    | '->' varDefList
    | 'global' idRef (',' idRef)*
    | 'inline' ID '{' inlineEntry* '}'
    ;

inlineEntry
    : ID '=' STRING
    ;

// --- Source-level metas ---
metasBlock
    : 'metas' '{' metaEntry (',' metaEntry)* '}'
    ;

// --- Process ---
processDecl
    : idRef ':=' functionRef '{' processElement* '}'
    | idRef ':=' functionRef processInline        // one-liner
    ;

processInline
    : processAttr+
    ;

functionRef
    : 'internal' idRef
    | idRef
    ;

processElement
    : inputsDecl
    | outputsDecl
    | metaDecl
    | timeoutDecl
    | cacheDecl
    | conditionDecl
    | triesDecl
    | tagDecl
    | anchorDecl
    | priorityDecl
    | preFunctionDecl
    | postFunctionDecl
    | nameDecl
    | paramsDecl
    | subProcessBlock
    ;

processAttr
    : inputsDecl
    | outputsDecl
    | metaDecl
    | timeoutDecl
    | cacheDecl
    | conditionDecl
    | triesDecl
    | tagDecl
    | anchorDecl
    | priorityDecl
    | nameDecl
    | paramsDecl
    ;

// --- Inputs / Outputs ---
inputsDecl
    : '<-' varDefList
    ;

outputsDecl
    : '->' varDefList
    ;

varDefList
    : varDef (',' varDef)*
    ;

varDef
    : idRef (':' varModifier (',' varModifier)*)? '?'?
    ;

varModifier
    : 'type' '=' ID
    | 'ext' '=' STRING
    | 'nullable'
    | 'array'
    | 'parentContext'
    | 'sourcing' '=' ID
    ;

// --- Meta ---
metaDecl
    : 'meta' '{' metaEntry (',' metaEntry)* '}'
    | 'meta' metaEntry (',' metaEntry)*
    ;

metaEntry
    : idRef '=' (idRef | STRING)
    ;

// --- Process attributes ---
nameDecl
    : 'name' STRING
    ;

paramsDecl
    : 'params' STRING
    ;

timeoutDecl
    : 'timeout' INT
    ;

cacheDecl
    : 'cache' cacheOption (',' cacheOption)*
    ;

cacheOption
    : 'on'
    | 'off'
    | 'omitInline'
    | 'cacheMeta'
    ;

conditionDecl
    : 'when' conditionExpr ('skip' skipPolicy)?
    ;

skipPolicy
    : 'normal'
    | 'always'
    ;

// --- Condition expressions (transpiled to SpEL) ---
conditionExpr
    : '(' conditionExpr ')'                                   # condGrouped
    | '!' conditionExpr                                        # condNot
    | conditionExpr '&&' conditionExpr                         # condAnd
    | conditionExpr '||' conditionExpr                         # condOr
    | conditionExpr '?' conditionExpr ':' conditionExpr        # condTernary
    | compareExpr                                              # condCompare
    | idRef                                                    # condBareBoolean
    | 'true'                                                   # condTrue
    | 'false'                                                  # condFalse
    ;

compareExpr
    : arithmeticExpr compOp arithmeticExpr
    ;

compOp
    : '>' | '<' | '>=' | '<=' | '==' | '!='
    ;

arithmeticExpr
    : arithmeticExpr ('+' | '-') arithmeticExpr        # arithAddSub
    | arithmeticExpr ('*' | '/' | '%') arithmeticExpr  # arithMulDivMod
    | '(' arithmeticExpr ')'                           # arithGrouped
    | idRef                                            # arithIdRef
    | INT                                              # arithInt
    | STRING                                           # arithString
    ;

triesDecl
    : 'tries' INT
    ;

tagDecl
    : 'tag' ID
    ;

// DSL v3 (072): the anchor mark - a named place in the ExecContext a re-execution starts from
anchorDecl
    : 'anchor' ID
    ;

priorityDecl
    : 'priority' '-'? INT
    ;

preFunctionDecl
    : 'pre' functionRef
    ;

postFunctionDecl
    : 'post' functionRef
    ;

// --- SubProcesses ---
subProcessBlock
    : 'sequential' '{' processOrControl* '}'
    | 'parallel' '{' processOrControl* '}'      // logic: and
    | 'race' '{' processOrControl* '}'          // logic: or
    ;

processOrControl
    : processDecl
    | forLoop
    | templateCall
    | subProcessBlock
    | graftDecl
    ;

// --- Templates ---
templateDecl
    : 'template' ID '(' paramList? ')' '{' processOrControl* '}'
    ;

paramList
    : ID (',' ID)*
    ;

templateCall
    : '@' ID '(' argList? ')'
    ;

argList
    : arg (',' arg)*
    ;

arg
    : idRef
    | INT
    | STRING
    ;

// --- For loop ---
forLoop
    : 'for' ID 'in' INT '..' INT '{' processOrControl* '}'
    ;

// --- Groups (DSL v2): a named, I/O-contracted, reset-pointed, reusable body ---
// group g (<- inA, inB) (-> outC) reset-point head { ... }
groupDecl
    : 'group' ID groupInputs? groupOutputs? ('reset-point' idRef)? '{' processOrControl* '}'
    ;

groupInputs
    : '(' '<-' varDefList ')'
    ;

groupOutputs
    : '(' '->' varDefList ')'
    ;

// --- Graft (DSL v2): runtime instantiation of a group in the same EC, expanded natively ---
// graft g bind (inA, inB -> outC) driver run-now at target
// DSL v4 (078): `repeat until <condition> max <n>` grafts the group again, round by round, while the condition over the
// last round's outputs is false and fewer than n rounds ran
// `carry (out -> in, ...)`: round n's output `out` is bound to round n+1's input `in`. A Variable is immutable, so a
// carried value always changes its name: a group's input and output never share one
graftDecl
    : 'graft' idRef graftBind? graftDriver? graftAt? graftRepeat?
    ;

graftRepeat
    : 'repeat' 'until' conditionExpr 'max' INT graftCarry?
    ;

graftCarry
    : 'carry' '(' carryPair (',' carryPair)* ')'
    ;

carryPair
    : idRef '->' idRef
    ;

graftBind
    : 'bind' '(' idRefList? ('->' idRefList)? ')'
    ;

idRefList
    : idRef (',' idRef)*
    ;

graftDriver
    : 'driver' ('place-now' | 'run-now')
    ;

graftAt
    : 'at' idRef
    ;

// --- Parameterized identifiers ---
// Supports: simpleId, some{L}, some{L+1}, some.complex.id{L}
// DSL v3 (072): 'anchor' may start an idRef (a variable or meta key named anchor) but never continues one, so in
// `-> out1 anchor reset` and `internal mh.nop anchor reset` the idRef ends before the anchor mark
// An idRef continues only with a part that touches the previous one, no whitespace between them. Without that a keyword
// on the next line was read as part of the identifier: `<- a` followed by `global g1` gave one input "aglobalg1".
idRef
    : idPart ( {!"anchor".equals(_input.LT(1).getText())
                && _input.LT(1).getStartIndex() == _input.LT(-1).getStopIndex() + 1}? idPart )*
    ;

idPart
    : ID
    | keyword                             // allow keywords as identifiers in idRef context
    | DEF_REF                             // ${name} constant substitution
    | '{' ID '}'                          // simple param substitution
    | '{' ID '+' INT '}'                  // param + offset
    | '{' ID '-' INT '}'                  // param - offset
    ;

// Keywords that may also appear as identifiers (e.g. meta keys)
keyword
    : 'source' | 'strict' | 'clean' | 'instances' | 'variables' | 'global' | 'inline'
    | 'metas' | 'meta' | 'name' | 'timeout' | 'cache' | 'when' | 'skip'
    | 'tries' | 'tag' | 'priority' | 'pre' | 'post' | 'params'
    | 'sequential' | 'parallel' | 'race' | 'template' | 'for' | 'in'
    | 'group' | 'reset-point' | 'graft'
    | 'repeat' | 'until' | 'max' | 'carry'
    | 'successors' | 'by' | 'person'
    | 'anchor'
    | 'internal' | 'type' | 'description' | 'ext' | 'nullable' | 'array' | 'parentContext' | 'sourcing'
    | 'on' | 'off' | 'omitInline' | 'cacheMeta'
    | 'normal' | 'always'
    | 'def'
    ;

// =====================================================================
// Lexer Rules
// =====================================================================

// Keywords are handled as literal strings in parser rules

INT     : [0-9]+ ;

STRING  : '"' (~["\\\r\n] | '\\' .)* '"'
        | '\'' (~['\\\r\n] | '\\' .)* '\''
        ;

// ${name} — reference to a def constant, resolved by visitor
DEF_REF : '$' '{' [a-zA-Z_] [a-zA-Z0-9_]* '}' ;

// Allows dots, hyphens for function codes like mhdg-rg.call-cc
// Colons are NOT in ID — they are handled as separators in idPart for version suffixes
// Variable names (strict) won't have these - validated in visitor
ID      : [a-zA-Z_] [a-zA-Z0-9_.\-]* ;

LINE_COMMENT  : '//' ~[\r\n]* -> skip ;
BLOCK_COMMENT : '/*' .*? '*/' -> skip ;

WS : [ \t\r\n]+ -> skip ;
