/*
 * Metaheuristic, Copyright (C) 2017-2026, Innovation platforms, LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package ai.metaheuristic.commons.graph.source_code_graph;

import ai.metaheuristic.ai.dispatcher.source_code.graph.mhsc.MhSourceCodeBaseVisitor;
import ai.metaheuristic.ai.dispatcher.source_code.graph.mhsc.MhSourceCodeLexer;
import ai.metaheuristic.ai.dispatcher.source_code.graph.mhsc.MhSourceCodeParser;
import ai.metaheuristic.api.EnumsApi;
import ai.metaheuristic.api.data.SourceCodeGraph;
import ai.metaheuristic.api.data.exec_context.ExecContextApiData;
import ai.metaheuristic.api.data.exec_context.ExecContextParams;
import ai.metaheuristic.commons.exceptions.SourceCodeGraphException;
import ai.metaheuristic.commons.graph.ExecContextProcessGraphService;
import ai.metaheuristic.commons.utils.ContextUtils;
import org.antlr.v4.runtime.*;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static ai.metaheuristic.commons.CommonConsts.MH_FINISH_FUNCTION;
import static ai.metaheuristic.commons.CommonConsts.TOP_LEVEL_CONTEXT_ID;

/**
 * @author Serge
 * Date: 3/2026
 * Parses .mhsc (MH SourceCode DSL) files into SourceCodeData.SourceCodeGraph
 */
public class SourceCodeGraphLanguageMhsc implements SourceCodeGraphLanguage {

    @Override
    public SourceCodeGraph parse(String sourceCode, Supplier<String> contextIdSupplier) {
        MhSourceCodeLexer lexer = new MhSourceCodeLexer(CharStreams.fromString(sourceCode));
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        MhSourceCodeParser parser = new MhSourceCodeParser(tokens);

        // Throw on syntax errors instead of printing to stderr
        parser.removeErrorListeners();
        parser.addErrorListener(new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol,
                                    int line, int charPositionInLine, String msg, RecognitionException e) {
                throw new SourceCodeGraphException("564.200 Syntax error at line " + line + ":" + charPositionInLine + " " + msg);
            }
        });

        MhSourceCodeParser.CompilationUnitContext tree = parser.compilationUnit();
        MhscVisitor visitor = new MhscVisitor(contextIdSupplier);
        visitor.visit(tree);
        return visitor.getGraph();
    }


    public static String unquote(String s) {
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1)
                .replace("\\\"", "\"")
                .replace("\\'", "'")
                .replace("\\\\", "\\");
        }
        return s;
    }

    /**
     * AST visitor that directly constructs SourceCodeData.SourceCodeGraph.
     */
    static class MhscVisitor extends MhSourceCodeBaseVisitor<Void> {

        private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MhscVisitor.class);

        private final Supplier<String> contextIdSupplier;
        private final SourceCodeGraph scg = new SourceCodeGraph();
        private final Set<String> processCodes = new HashSet<>();
        private final Map<String, Long> ids = new HashMap<>();
        private final AtomicLong currId = new AtomicLong();

        // Template storage
        private final Map<String, MhSourceCodeParser.TemplateDeclContext> templates = new HashMap<>();
        // def constants: def name = "value"
        private final Map<String, String> defConstants = new HashMap<>();
        // For-loop variable bindings during expansion
        private final Map<String, Integer> loopVariables = new HashMap<>();

        // Track current context during tree walk
        private String currentInternalContextId;
        private Set<ExecContextApiData.ProcessVertex> parentProcesses;
        private boolean finishPresent = false;
        // DSL v4 (078): every repeated graft and the names its `until` reads - checked against its group's outputs once the
        // walk is over, because a group may be declared after the graft that uses it
        private final Map<ExecContextParams.Graft, Set<String>> repeatedGrafts = new IdentityHashMap<>();

        MhscVisitor(Supplier<String> contextIdSupplier) {
            this.contextIdSupplier = contextIdSupplier;
            this.currentInternalContextId = contextIdSupplier.get();
            this.parentProcesses = new HashSet<>();
        }

        SourceCodeGraph getGraph() {
            if (scg.uid == null || scg.uid.isBlank()) {
                throw new SourceCodeGraphException("564.190 uid is required in source declaration");
            }
            if (!finishPresent) {
                addFinishProcess();
            }
            applyGlobalContext(scg);
            // DSL v3 (072): one anchor name per line
            checkUniqueAnchorsPerLine(scg.processes);
            for (ExecContextParams.Group g : scg.groups) {
                checkUniqueAnchorsPerLine(g.body);
            }
            checkRepeatedGrafts(scg.groups, repeatedGrafts);
            return scg;
        }

        /**
         * DSL v4 (078, Phase 1): the `until` of a repeated graft reads only outputs of the grafted group - the variables
         * one round leaves for the condition. A condition that reads no variable at all (`until false`) is allowed.
         */
        static void checkRepeatedGrafts(List<ExecContextParams.Group> groups, Map<ExecContextParams.Graft, Set<String>> repeatedGrafts) {
            repeatedGrafts.forEach((graft, names) -> {
                final ExecContextParams.Group group = groups.stream().filter(g -> g.name.equals(graft.groupName)).findFirst().orElse(null);
                if (group == null) {
                    throw new SourceCodeGraphException("01.564.570 the repeated graft names group '" + graft.groupName + "', which isn't declared");
                }
                final Set<String> outputs = group.outputs.stream().map(v -> v.name).collect(Collectors.toSet());
                for (String name : names) {
                    if (!outputs.contains(name)) {
                        throw new SourceCodeGraphException("01.564.580 'until' of the repeated graft of group '" + graft.groupName
                                + "' reads '" + name + "', which is no output of the group, outputs: " + new TreeSet<>(outputs));
                    }
                }
                // a Variable is immutable: a round's input, bound at the round's ctx before its Tasks exist, is never one of
                // its outputs - so a group repeated by a graft has no input and output of one name; a value is carried
                // from round to round under another name
                final Set<String> inputs = group.inputs.stream().map(v -> v.name).collect(Collectors.toSet());
                final Set<String> both = new TreeSet<>(inputs);
                both.retainAll(outputs);
                if (!both.isEmpty()) {
                    throw new SourceCodeGraphException("01.564.610 group '" + graft.groupName + "' of a repeated graft has an "
                            + "input and an output of one name: " + both + " - a Variable is immutable, carry the value under another "
                            + "name: carry (<output> -> <input>)");
                }
                final Set<String> carriedInputs = new HashSet<>();
                for (ExecContextParams.Carry c : graft.repeatCarry) {
                    if (!outputs.contains(c.output)) {
                        throw new SourceCodeGraphException("01.564.620 'carry' of the repeated graft of group '" + graft.groupName
                                + "' takes '" + c.output + "', which is no output of the group, outputs: " + new TreeSet<>(outputs));
                    }
                    if (!inputs.contains(c.input)) {
                        throw new SourceCodeGraphException("01.564.630 'carry' of the repeated graft of group '" + graft.groupName
                                + "' gives '" + c.input + "', which is no input of the group, inputs: " + new TreeSet<>(inputs));
                    }
                    if (!carriedInputs.add(c.input)) {
                        throw new SourceCodeGraphException("01.564.640 'carry' of the repeated graft of group '" + graft.groupName
                                + "' gives input '" + c.input + "' twice");
                    }
                }
            });
        }

        /** DSL v4 (078, Phase 3): {@code successors { on "<outcome>" -> "<source-code uid>" [by person] }}, one per outcome. */
        private void visitSuccessors(MhSourceCodeParser.SuccessorsBlockContext ctx) {
            for (MhSourceCodeParser.SuccessorDeclContext d : ctx.successorDecl()) {
                final String outcome = unquote(d.STRING(0).getText());
                final String uid = unquote(d.STRING(1).getText());
                if (outcome.isBlank() || uid.isBlank()) {
                    throw new SourceCodeGraphException("01.564.590 a successor needs an outcome and a source code uid, outcome: '"
                            + outcome + "', uid: '" + uid + "'");
                }
                if (scg.successors.stream().anyMatch(s -> s.outcome().equals(outcome))) {
                    throw new SourceCodeGraphException("01.564.600 outcome '" + outcome + "' has two successors");
                }
                scg.successors.add(new SourceCodeGraph.Successor(outcome, uid, d.getChildCount() > 4));
            }
        }

        /** DSL v4 (078): the names every idRef of a condition resolves to. */
        private Set<String> conditionNames(org.antlr.v4.runtime.tree.ParseTree tree) {
            final Set<String> names = new LinkedHashSet<>();
            if (tree instanceof MhSourceCodeParser.IdRefContext ir) {
                names.add(resolveIdRef(ir));
                return names;
            }
            for (int i = 0; i < tree.getChildCount(); i++) {
                names.addAll(conditionNames(tree.getChild(i)));
            }
            return names;
        }

        /**
         * A Variable whose name is declared {@code global} in a variables block is a Global Variable wherever it is used -
         * the source's own I/O, a process's I/O, a group body process's I/O - as {@link SourceCodeGraphLanguageYaml}
         * resolves it. Done once the walk is over, so where the declaration stands in the source does not matter.
         * Without it a global process input was compiled as local, and Task init looked for a local Variable (179.120).
         */
        static void applyGlobalContext(SourceCodeGraph scg) {
            if (scg.variables.globals == null || scg.variables.globals.isEmpty()) {
                return;
            }
            final Set<String> globals = new HashSet<>(scg.variables.globals);
            final Consumer<List<ExecContextParams.Variable>> markGlobals = vars -> vars.stream()
                    .filter(v -> globals.contains(v.name))
                    .forEach(v -> v.context = EnumsApi.VariableContext.global);
            markGlobals.accept(scg.variables.inputs);
            markGlobals.accept(scg.variables.outputs);
            Stream.concat(scg.processes.stream(), scg.groups.stream().flatMap(g -> g.body.stream()))
                    .forEach(p -> {
                        markGlobals.accept(p.inputs);
                        markGlobals.accept(p.outputs);
                    });
        }

        /**
         * DSL v3 (072, Phase 3): two processes of one line - the same {@code internalContextId} - must not carry the same
         * anchor name, so an anchor names one Task of a line at runtime.
         */
        static void checkUniqueAnchorsPerLine(List<ExecContextParams.Process> processes) {
            final Map<String, String> seen = new HashMap<>();
            for (ExecContextParams.Process p : processes) {
                if (p.anchor == null) {
                    continue;
                }
                final String key = p.internalContextId + "|" + p.anchor;
                final String prev = seen.putIfAbsent(key, p.processCode);
                if (prev != null) {
                    throw new SourceCodeGraphException("01.564.540 anchor '" + p.anchor + "' is declared by two processes of one line "
                            + "(internalContextId " + p.internalContextId + "): '" + prev + "' and '" + p.processCode + "'");
                }
            }
        }

        @Override
        public Void visitSourceDecl(MhSourceCodeParser.SourceDeclContext ctx) {
            // Extract uid from source declaration: source "uid" (options) { ... }
            scg.uid = unquote(ctx.STRING().getText());

            // Process source options
            if (ctx.sourceOptions() != null) {
                for (MhSourceCodeParser.SourceOptionContext opt : ctx.sourceOptions().sourceOption()) {
                    if (opt.getText().equals("clean")) {
                        scg.clean = true;
                    } else if (opt.getText().startsWith("instances")) {
                        scg.instances = Integer.parseInt(opt.INT().getText());
                    } else if (opt.getText().startsWith("ac")) {
                        scg.ac = new SourceCodeGraph.AccessControl(unquote(opt.STRING().getText()));
                    } else if (opt.getText().startsWith("type")) {
                        scg.type = unquote(opt.STRING().getText());
                    } else if (opt.getText().startsWith("description")) {
                        scg.description = unquote(opt.STRING().getText());
                    }
                }
            }

            // Visit children (variables, processes, etc.)
            if (ctx.sourceBody() != null) {
                for (MhSourceCodeParser.SourceElementContext elem : ctx.sourceBody().sourceElement()) {
                    if (elem.variablesBlock() != null) {
                        visitVariablesBlock(elem.variablesBlock());
                    } else if (elem.defDecl() != null) {
                        processDefDecl(elem.defDecl());
                    } else if (elem.metasBlock() != null) {
                        parseSourceMetas(elem.metasBlock());
                    } else if (elem.templateDecl() != null) {
                        visitTemplateDecl(elem.templateDecl());
                    } else if (elem.groupDecl() != null) {
                        visitGroupDecl(elem.groupDecl());
                    } else if (elem.successorsBlock() != null) {
                        visitSuccessors(elem.successorsBlock());
                    } else if (elem.forLoop() != null) {
                        processForLoop(elem.forLoop(), currentInternalContextId, parentProcesses);
                    } else if (elem.processDecl() != null) {
                        parentProcesses = processProcessDecl(elem.processDecl(), currentInternalContextId, parentProcesses);
                    }
                }
            }
            return null;
        }

        @Override
        public Void visitVariablesBlock(MhSourceCodeParser.VariablesBlockContext ctx) {
            for (MhSourceCodeParser.VariablesElementContext elem : ctx.variablesElement()) {
                if (elem.getStart().getText().equals("<-")) {
                    // inputs
                    for (MhSourceCodeParser.VarDefContext vd : elem.varDefList().varDef()) {
                        scg.variables.inputs.add(varDefToVariable(vd));
                    }
                } else if (elem.getStart().getText().equals("->")) {
                    // outputs
                    for (MhSourceCodeParser.VarDefContext vd : elem.varDefList().varDef()) {
                        scg.variables.outputs.add(varDefToVariable(vd));
                    }
                } else if (elem.getStart().getText().equals("global")) {
                    // globals
                    if (scg.variables.globals == null) {
                        scg.variables.globals = new ArrayList<>();
                    }
                    for (MhSourceCodeParser.IdRefContext idRef : elem.idRef()) {
                        scg.variables.globals.add(resolveIdRef(idRef));
                    }
                } else if (elem.getStart().getText().equals("inline")) {
                    // inline variables
                    String inlineName = elem.ID().getText();
                    Map<String, String> entries = new LinkedHashMap<>();
                    for (MhSourceCodeParser.InlineEntryContext ie : elem.inlineEntry()) {
                        entries.put(ie.ID().getText(), unquote(ie.STRING().getText()));
                    }
                    scg.variables.inline.put(inlineName, entries);
                }
            }
            return null;
        }

        private void parseSourceMetas(MhSourceCodeParser.MetasBlockContext ctx) {
            for (MhSourceCodeParser.MetaEntryContext me : ctx.metaEntry()) {
                Map<String, String> entry = new LinkedHashMap<>();
                String key = resolveIdRef(me.idRef(0));
                String value;
                if (me.STRING() != null) {
                    value = resolveStringTemplateParams(unquote(me.STRING().getText()));
                } else {
                    value = resolveIdRef(me.idRef(1));
                }
                entry.put(key, value);
                scg.metas.add(entry);
            }
        }

        @Override
        public Void visitTemplateDecl(MhSourceCodeParser.TemplateDeclContext ctx) {
            templates.put(ctx.ID().getText(), ctx);
            return null;
        }

        // --- Groups (DSL v2): compile a `group` into a first-class v6 group entry (name + declared
        //     <-/-> I/O contract + own internalContextId namespace + reset-point ref + body). The body
        //     is NOT part of the pipeline - a group is instantiated at runtime (attachGroup), so its
        //     processes are moved OUT of the main graph into the group body. ---
        public Void visitGroupDecl(MhSourceCodeParser.GroupDeclContext ctx) {
            String groupName = ctx.ID().getText();
            ExecContextParams.Group group = new ExecContextParams.Group(groupName);

            // Declared I/O contract (O6): the group's <- inputs / -> outputs.
            if (ctx.groupInputs() != null) {
                for (MhSourceCodeParser.VarDefContext vd : ctx.groupInputs().varDefList().varDef()) {
                    group.inputs.add(varDefToExecVariable(vd));
                }
            }
            if (ctx.groupOutputs() != null) {
                for (MhSourceCodeParser.VarDefContext vd : ctx.groupOutputs().varDefList().varDef()) {
                    group.outputs.add(varDefToExecVariable(vd));
                }
            }

            // The group keeps its OWN internalContextId namespace (reusable); only instantiated tasks
            // are rebased onto a target (attachGroup / Phase 0). Its body root context is fresh.
            String groupRootCtx = contextIdSupplier.get();
            group.internalContextId = groupRootCtx;

            // reset-point <processCode> - a stable re-entry handle into the body, stored as a ref only
            // (the per-instance task id is captured at graft time).
            if (ctx.idRef() != null) {
                group.resetPointProcessCode = resolveIdRef(ctx.idRef());
            }

            // Build the body by reusing the process/subprocess machinery (full attribute + nesting
            // fidelity), then MOVE the produced processes out of the main graph into group.body. The
            // delta is a set-difference on the vertex set so nested subprocess vertices are captured
            // and removed cleanly.
            int processesBefore = scg.processes.size();
            Set<ExecContextApiData.ProcessVertex> vertsBefore = new HashSet<>(scg.processGraph.vertexSet());

            Set<ExecContextApiData.ProcessVertex> parents = new HashSet<>();
            for (MhSourceCodeParser.ProcessOrControlContext poc : ctx.processOrControl()) {
                if (poc.processDecl() != null) {
                    parents = processProcessDecl(poc.processDecl(), groupRootCtx, parents);
                } else if (poc.forLoop() != null) {
                    parents = processForLoop(poc.forLoop(), groupRootCtx, parents);
                } else if (poc.templateCall() != null) {
                    parents = processTemplateCall(poc.templateCall(), groupRootCtx, parents);
                } else if (poc.graftDecl() != null) {
                    // in-band graft inside a group body (recursion): built as a graft node; recursive
                    // expansion at instantiation is a follow-on (top-level grafts expand first).
                    parents = buildGraftNode(poc.graftDecl(), groupRootCtx, parents);
                }
            }

            List<ExecContextParams.Process> bodyProcesses =
                    new ArrayList<>(scg.processes.subList(processesBefore, scg.processes.size()));
            group.body.addAll(bodyProcesses);
            scg.processes.subList(processesBefore, scg.processes.size()).clear();

            Set<ExecContextApiData.ProcessVertex> newVerts = new HashSet<>(scg.processGraph.vertexSet());
            newVerts.removeAll(vertsBefore);
            for (ExecContextApiData.ProcessVertex v : newVerts) {
                scg.processGraph.removeVertex(v);
            }

            scg.groups.add(group);
            return null;
        }

        private void processDefDecl(MhSourceCodeParser.DefDeclContext ctx) {
            String name = ctx.ID(0).getText();
            String value;
            if (ctx.STRING() != null) {
                value = unquote(ctx.STRING().getText());
            } else {
                // ID value (second ID token)
                value = ctx.ID(1).getText();
            }
            defConstants.put(name, value);
        }

        /**
         * Process a processDecl and return the set of "last" vertices for chaining.
         */
        private Set<ExecContextApiData.ProcessVertex> processProcessDecl(
                MhSourceCodeParser.ProcessDeclContext ctx,
                String internalContextId,
                Set<ExecContextApiData.ProcessVertex> parents) {

            String processCode = resolveIdRef(ctx.idRef());

            if (finishPresent) {
                throw new SourceCodeGraphException("564.240 Process '"+processCode+"' is declared after mh.finish. mh.finish must be the last process in the source code, move it after all other processes or remove it to let it be auto-generated");
            }

            checkProcessCode(processCode);

            ExecContextParams.Process process = new ExecContextParams.Process();
            process.processCode = processCode;
            process.processName = processCode; // default, may be overridden by nameDecl
            process.internalContextId = internalContextId;

            // Function reference
            MhSourceCodeParser.FunctionRefContext funcRef = ctx.functionRef();
            process.function = parseFunctionRef(funcRef);

            // Process attributes
            EnumsApi.@Nullable SourceCodeSubProcessLogic subProcessLogic = null;
            List<MhSourceCodeParser.ProcessOrControlContext> subProcessChildren = null;

            if (ctx.processElement() != null) {
                // Block form: processDecl with { processElement* }
                for (MhSourceCodeParser.ProcessElementContext pe : ctx.processElement()) {
                    if (pe.inputsDecl() != null) {
                        parseInputs(pe.inputsDecl(), process);
                    } else if (pe.outputsDecl() != null) {
                        parseOutputs(pe.outputsDecl(), process);
                    } else if (pe.metaDecl() != null) {
                        parseMeta(pe.metaDecl(), process);
                    } else if (pe.timeoutDecl() != null) {
                        process.timeoutBeforeTerminate = Long.parseLong(pe.timeoutDecl().INT().getText());
                    } else if (pe.cacheDecl() != null) {
                        process.cache = parseCacheDecl(pe.cacheDecl());
                    } else if (pe.conditionDecl() != null) {
                        process.condition = emitSpelCondition(pe.conditionDecl().conditionExpr());
                    } else if (pe.triesDecl() != null) {
                        process.triesAfterError = Integer.parseInt(pe.triesDecl().INT().getText());
                    } else if (pe.tagDecl() != null) {
                        process.tag = pe.tagDecl().ID().getText();
                    } else if (pe.anchorDecl() != null) {
                        process.anchor = pe.anchorDecl().ID().getText();
                    } else if (pe.priorityDecl() != null) {
                        process.priority = parsePriority(pe.priorityDecl());
                    } else if (pe.preFunctionDecl() != null) {
                        // the grammar still accepts the declaration on purpose: parsing it and rejecting it
                        // here names the offending process, where a grammar removal would only produce a
                        // syntax error pointing at a token
                        throw new SourceCodeGraphException(
                            "01.564.500 preFunctions are not supported anymore, found one in process '" + processCode + "'");
                    } else if (pe.postFunctionDecl() != null) {
                        throw new SourceCodeGraphException(
                            "01.564.520 postFunctions are not supported anymore, found one in process '" + processCode + "'");
                    } else if (pe.nameDecl() != null) {
                        process.processName = unquote(pe.nameDecl().STRING().getText());
                    } else if (pe.paramsDecl() != null) {
                        process.function = new ExecContextParams.FunctionDefinition(
                                process.function.code, unquote(pe.paramsDecl().STRING().getText()),
                                process.function.context, process.function.refType);
                    } else if (pe.subProcessBlock() != null) {
                        MhSourceCodeParser.SubProcessBlockContext spb = pe.subProcessBlock();
                        if (spb.getStart().getText().equals("sequential")) {
                            subProcessLogic = EnumsApi.SourceCodeSubProcessLogic.sequential;
                        } else if (spb.getStart().getText().equals("parallel")) {
                            subProcessLogic = EnumsApi.SourceCodeSubProcessLogic.and;
                        } else if (spb.getStart().getText().equals("race")) {
                            subProcessLogic = EnumsApi.SourceCodeSubProcessLogic.or;
                        }
                        subProcessChildren = spb.processOrControl();
                    }
                }
            } else if (ctx.processInline() != null) {
                // One-liner form
                for (MhSourceCodeParser.ProcessAttrContext pa : ctx.processInline().processAttr()) {
                    if (pa.inputsDecl() != null) {
                        parseInputs(pa.inputsDecl(), process);
                    } else if (pa.outputsDecl() != null) {
                        parseOutputs(pa.outputsDecl(), process);
                    } else if (pa.metaDecl() != null) {
                        parseMeta(pa.metaDecl(), process);
                    } else if (pa.timeoutDecl() != null) {
                        process.timeoutBeforeTerminate = Long.parseLong(pa.timeoutDecl().INT().getText());
                    } else if (pa.cacheDecl() != null) {
                        process.cache = parseCacheDecl(pa.cacheDecl());
                    } else if (pa.conditionDecl() != null) {
                        process.condition = emitSpelCondition(pa.conditionDecl().conditionExpr());
                    } else if (pa.triesDecl() != null) {
                        process.triesAfterError = Integer.parseInt(pa.triesDecl().INT().getText());
                    } else if (pa.tagDecl() != null) {
                        process.tag = pa.tagDecl().ID().getText();
                    } else if (pa.anchorDecl() != null) {
                        process.anchor = pa.anchorDecl().ID().getText();
                    } else if (pa.priorityDecl() != null) {
                        process.priority = parsePriority(pa.priorityDecl());
                    } else if (pa.nameDecl() != null) {
                        process.processName = unquote(pa.nameDecl().STRING().getText());
                    } else if (pa.paramsDecl() != null) {
                        process.function = new ExecContextParams.FunctionDefinition(
                                process.function.code, unquote(pa.paramsDecl().STRING().getText()),
                                process.function.context, process.function.refType);
                    }
                }
            }

            process.logic = subProcessLogic;
            scg.processes.add(process);

            ExecContextApiData.ProcessVertex vertex = createProcessVertex(processCode, internalContextId);
            ExecContextProcessGraphService.addProcessVertexToGraph(scg.processGraph, vertex, parents);
            log.info("564.ADD-VERTEX process={} parents={}", processCode, parents.stream().map(p->p.process).collect(java.util.stream.Collectors.joining(",")));

            if (MH_FINISH_FUNCTION.equals(process.function.code)) {
                finishPresent = true;
            }

            // Process subProcesses if present
            if (subProcessLogic != null && subProcessChildren != null && !subProcessChildren.isEmpty()) {
                return processSubProcessChildren(subProcessChildren, subProcessLogic, vertex, internalContextId);
            }

            Set<ExecContextApiData.ProcessVertex> result = new HashSet<>();
            result.add(vertex);
            return result;
        }

        private Set<ExecContextApiData.ProcessVertex> processSubProcessChildren(
                List<MhSourceCodeParser.ProcessOrControlContext> children,
                EnumsApi.SourceCodeSubProcessLogic logic,
                ExecContextApiData.ProcessVertex parentVertex,
                String parentInternalContextId) {

            Set<ExecContextApiData.ProcessVertex> lastProcesses = new HashSet<>();
            Set<ExecContextApiData.ProcessVertex> tempLastProcesses = new HashSet<>();
            tempLastProcesses.add(parentVertex);
            String subInternalContextId = null;
            List<ExecContextApiData.ProcessVertex> andProcesses = new ArrayList<>();
            // Accumulate recursive leaves from ALL 'and' children, not just the last one
            Set<ExecContextApiData.ProcessVertex> allAndLastProcesses = new HashSet<>();

            if (logic == EnumsApi.SourceCodeSubProcessLogic.sequential) {
                subInternalContextId = parentInternalContextId + ContextUtils.CONTEXT_DIGIT_SEPARATOR + contextIdSupplier.get();
            }

            for (MhSourceCodeParser.ProcessOrControlContext poc : children) {
                if (logic == EnumsApi.SourceCodeSubProcessLogic.and || logic == EnumsApi.SourceCodeSubProcessLogic.or) {
                    subInternalContextId = parentInternalContextId + ContextUtils.CONTEXT_DIGIT_SEPARATOR + contextIdSupplier.get();
                    tempLastProcesses.add(parentVertex);
                }

                if (subInternalContextId == null) {
                    throw new IllegalStateException("564.280 (subInternalContextId==null)");
                }

                Set<ExecContextApiData.ProcessVertex> tempParents;
                if (logic == EnumsApi.SourceCodeSubProcessLogic.and || logic == EnumsApi.SourceCodeSubProcessLogic.or) {
                    tempParents = new HashSet<>();
                    tempParents.add(parentVertex);
                } else {
                    tempParents = tempLastProcesses;
                }

                if (poc.processDecl() != null) {
                    tempLastProcesses = processProcessDecl(poc.processDecl(), subInternalContextId, tempParents);
                } else if (poc.forLoop() != null) {
                    tempLastProcesses = processForLoop(poc.forLoop(), subInternalContextId, tempParents);
                } else if (poc.templateCall() != null) {
                    tempLastProcesses = processTemplateCall(poc.templateCall(), subInternalContextId, tempParents);
                } else if (poc.subProcessBlock() != null) {
                    // Nested sub-process block - create a synthetic nop? No, just recurse directly.
                    // Actually this shouldn't happen in current grammar usage.
                    throw new SourceCodeGraphException("564.300 Nested sub-process blocks not directly supported");
                } else if (poc.graftDecl() != null) {
                    tempLastProcesses = buildGraftNode(poc.graftDecl(), subInternalContextId, tempParents);
                }

                if (logic == EnumsApi.SourceCodeSubProcessLogic.and) {
                    // For 'and', collect recursive leaves from each branch.
                    // Exclude the direct child vertex itself (it has parentVertex as graph parent
                    // and has outgoing edges, i.e., it's not a leaf). Leaf branches (no subprocesses)
                    // are their own leaves and must be included.
                    for (ExecContextApiData.ProcessVertex v : tempLastProcesses) {
                        boolean isDirectChildOfParent = scg.processGraph.incomingEdgesOf(v).stream()
                                .anyMatch(e -> scg.processGraph.getEdgeSource(e).equals(parentVertex));
                        boolean hasChildren = scg.processGraph.outDegreeOf(v) > 0;
                        boolean included = !(isDirectChildOfParent && hasChildren);
                        log.info("564.AND-FILTER parent={} v={} isDirectChild={} hasChildren={} included={}", parentVertex.process, v.process, isDirectChildOfParent, hasChildren, included);
                        if (included) {
                            allAndLastProcesses.add(v);
                        }
                    }
                }
            }

            if (logic == EnumsApi.SourceCodeSubProcessLogic.sequential) {
                lastProcesses.addAll(tempLastProcesses);
            }
            if (logic == EnumsApi.SourceCodeSubProcessLogic.and || logic == EnumsApi.SourceCodeSubProcessLogic.or) {
                log.info("564.AND-RESULT parent={} allAndLastProcesses={}", parentVertex.process, allAndLastProcesses.stream().map(p->p.process).collect(java.util.stream.Collectors.joining(",")));
                lastProcesses.addAll(allAndLastProcesses);
            }
            lastProcesses.add(parentVertex);
            log.info("564.RETURN parent={} lastProcesses={}", parentVertex.process, lastProcesses.stream().map(p->p.process).collect(java.util.stream.Collectors.joining(",")));


            return lastProcesses;
        }

        private Set<ExecContextApiData.ProcessVertex> processForLoop(
                MhSourceCodeParser.ForLoopContext ctx,
                String internalContextId,
                Set<ExecContextApiData.ProcessVertex> parents) {

            String loopVar = ctx.ID().getText();
            int start = Integer.parseInt(ctx.INT(0).getText());
            int end = Integer.parseInt(ctx.INT(1).getText());

            Set<ExecContextApiData.ProcessVertex> currentParents = parents;
            for (int i = start; i <= end; i++) {
                loopVariables.put(loopVar, i);
                for (MhSourceCodeParser.ProcessOrControlContext poc : ctx.processOrControl()) {
                    if (poc.processDecl() != null) {
                        currentParents = processProcessDecl(poc.processDecl(), internalContextId, currentParents);
                    } else if (poc.forLoop() != null) {
                        currentParents = processForLoop(poc.forLoop(), internalContextId, currentParents);
                    } else if (poc.templateCall() != null) {
                        currentParents = processTemplateCall(poc.templateCall(), internalContextId, currentParents);
                    } else if (poc.graftDecl() != null) {
                        currentParents = buildGraftNode(poc.graftDecl(), internalContextId, currentParents);
                    }
                }
            }
            loopVariables.remove(loopVar);
            return currentParents;
        }

        private Set<ExecContextApiData.ProcessVertex> processTemplateCall(
                MhSourceCodeParser.TemplateCallContext ctx,
                String internalContextId,
                Set<ExecContextApiData.ProcessVertex> parents) {

            String templateName = ctx.ID().getText();
            MhSourceCodeParser.TemplateDeclContext tmpl = templates.get(templateName);
            if (tmpl == null) {
                throw new SourceCodeGraphException("564.320 Unknown template: " + templateName);
            }

            // Bind template parameters to argument values
            Map<String, Integer> savedVars = new HashMap<>();
            List<String> paramNames = new ArrayList<>();
            if (tmpl.paramList() != null) {
                List<TerminalNode> paramIds = tmpl.paramList().ID();
                List<MhSourceCodeParser.ArgContext> args =
                        ctx.argList() != null ? ctx.argList().arg() : List.of();
                for (int i = 0; i < paramIds.size(); i++) {
                    String paramName = paramIds.get(i).getText();
                    paramNames.add(paramName);
                    // Save existing binding if any
                    if (loopVariables.containsKey(paramName)) {
                        savedVars.put(paramName, loopVariables.get(paramName));
                    }
                    if (i < args.size()) {
                        MhSourceCodeParser.ArgContext arg = args.get(i);
                        if (arg.INT() != null) {
                            loopVariables.put(paramName, Integer.parseInt(arg.INT().getText()));
                        } else if (arg.idRef() != null) {
                            // idRef arg — might be a loop variable reference like L
                            String argText = resolveIdRef(arg.idRef());
                            try {
                                loopVariables.put(paramName, Integer.parseInt(argText));
                            } catch (NumberFormatException e) {
                                // Non-numeric arg — not supported for parameterized ids
                            }
                        }
                    }
                }
            }

            Set<ExecContextApiData.ProcessVertex> currentParents = parents;
            for (MhSourceCodeParser.ProcessOrControlContext poc : tmpl.processOrControl()) {
                if (poc.processDecl() != null) {
                    currentParents = processProcessDecl(poc.processDecl(), internalContextId, currentParents);
                } else if (poc.forLoop() != null) {
                    currentParents = processForLoop(poc.forLoop(), internalContextId, currentParents);
                } else if (poc.templateCall() != null) {
                    currentParents = processTemplateCall(poc.templateCall(), internalContextId, currentParents);
                } else if (poc.graftDecl() != null) {
                    currentParents = buildGraftNode(poc.graftDecl(), internalContextId, currentParents);
                }
            }

            // Restore previous bindings
            for (String paramName : paramNames) {
                if (savedVars.containsKey(paramName)) {
                    loopVariables.put(paramName, savedVars.get(paramName));
                } else {
                    loopVariables.remove(paramName);
                }
            }

            return currentParents;
        }

        // ================= Helper methods =================

        private ExecContextParams.FunctionDefinition parseFunctionRef(MhSourceCodeParser.FunctionRefContext ctx) {
            if (ctx.getStart().getText().equals("internal")) {
                return new ExecContextParams.FunctionDefinition(
                        resolveIdRef(ctx.idRef()), null, EnumsApi.FunctionExecContext.internal, EnumsApi.FunctionRefType.code);
            } else {
                return new ExecContextParams.FunctionDefinition(
                        resolveIdRef(ctx.idRef()), null, EnumsApi.FunctionExecContext.external, EnumsApi.FunctionRefType.code);
            }
        }

        // In-band graft (DSL v2): an authored `graft <group> ...` inside a pipeline or group body. Its
        // dispatcher-native expansion (expand the named group here via attachGroup - NO mh.attach-group
        // task) is 025 Phase 6.3 and depends on the graft-node IR-representation decision. Until that lands
        // a fail-fast keeps an authored in-band graft from being SILENTLY DROPPED by the tree walk. The
        // out-of-band service path (attachGroup onto a live EC) is already available and unaffected.
        // In-band graft (DSL v2): build a native GROUP-CALL NODE - a graph vertex whose Process carries a
        // Graft tag (groupName + bindings + driver + at). It is NOT an internal function and NOT an
        // mh.attach-group task; the dispatcher recognizes p.graft!=null, skips task production for it, and
        // expands the named group here via attachGroup. The placeholder function is never executed.
        private Set<ExecContextApiData.ProcessVertex> buildGraftNode(
                MhSourceCodeParser.GraftDeclContext ctx, String internalContextId,
                Set<ExecContextApiData.ProcessVertex> parents) {
            String groupName = resolveIdRef(ctx.idRef());
            String processCode = "mh.graft." + groupName + "." + currId.incrementAndGet();
            checkProcessCode(processCode);

            ExecContextParams.Process process = new ExecContextParams.Process();
            process.processCode = processCode;
            process.processName = processCode;
            process.internalContextId = internalContextId;
            // placeholder function - never run; the dispatcher expands this node via attachGroup.
            process.function = new ExecContextParams.FunctionDefinition(
                    "mh.nop", null, EnumsApi.FunctionExecContext.internal, EnumsApi.FunctionRefType.code);

            ExecContextParams.Graft graft = new ExecContextParams.Graft(groupName);
            if (ctx.graftBind() != null) {
                List<MhSourceCodeParser.IdRefListContext> lists = ctx.graftBind().idRefList();
                if (!lists.isEmpty()) {
                    for (MhSourceCodeParser.IdRefContext ir : lists.get(0).idRef()) {
                        graft.inputBindings.add(resolveIdRef(ir));
                    }
                }
                if (lists.size() > 1) {
                    for (MhSourceCodeParser.IdRefContext ir : lists.get(1).idRef()) {
                        graft.outputBindings.add(resolveIdRef(ir));
                    }
                }
            }
            if (ctx.graftDriver() != null) {
                // graftDriver: 'driver' ('place-now' | 'run-now') -> the 2nd child is the driver value
                graft.driver = ctx.graftDriver().getChild(1).getText();
            }
            if (ctx.graftAt() != null) {
                graft.at = resolveIdRef(ctx.graftAt().idRef());
            }
            if (ctx.graftRepeat() != null) {
                // DSL v4 (078): `repeat until <condition> max <n>`
                final int max = Integer.parseInt(ctx.graftRepeat().INT().getText());
                if (max < 1) {
                    throw new SourceCodeGraphException("01.564.560 the repeated graft of group '" + groupName + "' must allow at least one round, max: " + max);
                }
                graft.repeatUntil = emitSpelCondition(ctx.graftRepeat().conditionExpr());
                graft.repeatMax = max;
                if (ctx.graftRepeat().graftCarry() != null) {
                    // `carry (out -> in, ...)`: round n's output `out` is bound to round n+1's input `in`
                    for (MhSourceCodeParser.CarryPairContext pair : ctx.graftRepeat().graftCarry().carryPair()) {
                        graft.repeatCarry.add(new ExecContextParams.Carry(resolveIdRef(pair.idRef(0)), resolveIdRef(pair.idRef(1))));
                    }
                }
                repeatedGrafts.put(graft, conditionNames(ctx.graftRepeat().conditionExpr()));
            }
            process.graft = graft;

            scg.processes.add(process);
            ExecContextApiData.ProcessVertex vertex = createProcessVertex(processCode, internalContextId);
            ExecContextProcessGraphService.addProcessVertexToGraph(scg.processGraph, vertex, parents);

            Set<ExecContextApiData.ProcessVertex> result = new HashSet<>();
            result.add(vertex);
            return result;
        }

        private void parseInputs(MhSourceCodeParser.InputsDeclContext ctx, ExecContextParams.Process process) {
            for (MhSourceCodeParser.VarDefContext vd : ctx.varDefList().varDef()) {
                ExecContextParams.Variable var = varDefToExecVariable(vd);
                process.inputs.add(var);
            }
        }

        private void parseOutputs(MhSourceCodeParser.OutputsDeclContext ctx, ExecContextParams.Process process) {
            for (MhSourceCodeParser.VarDefContext vd : ctx.varDefList().varDef()) {
                ExecContextParams.Variable var = varDefToExecVariable(vd);
                process.outputs.add(var);
            }
        }

        private void parseMeta(MhSourceCodeParser.MetaDeclContext ctx, ExecContextParams.Process process) {
            for (MhSourceCodeParser.MetaEntryContext me : ctx.metaEntry()) {
                Map<String, String> entry = new LinkedHashMap<>();
                String key = resolveIdRef(me.idRef(0));
                String value;
                if (me.STRING() != null) {
                    value = resolveStringTemplateParams(unquote(me.STRING().getText()));
                } else {
                    // idRef value
                    value = resolveIdRef(me.idRef(1));
                }
                entry.put(key, value);
                process.metas.add(entry);
            }
        }

        private static int parsePriority(MhSourceCodeParser.PriorityDeclContext ctx) {
            int val = Integer.parseInt(ctx.INT().getText());
            // Check if '-' token is present (grammar: 'priority' '-'? INT)
            return ctx.getText().contains("-") ? -val : val;
        }

        private ExecContextParams.Cache parseCacheDecl(MhSourceCodeParser.CacheDeclContext ctx) {
            boolean enabled = false;
            boolean omitInline = false;
            boolean cacheMeta = false;
            for (MhSourceCodeParser.CacheOptionContext opt : ctx.cacheOption()) {
                switch (opt.getText()) {
                    case "on" -> enabled = true;
                    case "off" -> enabled = false;
                    case "omitInline" -> omitInline = true;
                    case "cacheMeta" -> cacheMeta = true;
                }
            }
            return new ExecContextParams.Cache(enabled, omitInline, cacheMeta);
        }

        private ExecContextParams.Variable varDefToVariable(MhSourceCodeParser.VarDefContext ctx) {
            String name = resolveIdRef(ctx.idRef());
            ExecContextParams.Variable var = new ExecContextParams.Variable(name, EnumsApi.VariableContext.local, EnumsApi.DataSourcing.dispatcher,
                    null, null, null, null, null, null);
            applyVarModifiers(ctx, var);
            // Handle '?' shorthand for nullable
            if (ctx.getText().endsWith("?")) {
                var.setNullable(true);
            }
            return var;
        }

        private ExecContextParams.Variable varDefToExecVariable(MhSourceCodeParser.VarDefContext ctx) {
            String name = resolveIdRef(ctx.idRef());
            ExecContextParams.Variable var = new ExecContextParams.Variable(name, EnumsApi.VariableContext.local, EnumsApi.DataSourcing.dispatcher,
                    null, null, null, null, null, null);
            applyVarModifiers(ctx, var);
            // Handle '?' shorthand for nullable
            if (ctx.getText().endsWith("?")) {
                var.setNullable(true);
            }
            return var;
        }

        private void applyVarModifiers(MhSourceCodeParser.VarDefContext ctx, ExecContextParams.Variable var) {
            if (ctx.varModifier() != null) {
                for (MhSourceCodeParser.VarModifierContext mod : ctx.varModifier()) {
                    String modText = mod.getStart().getText();
                    switch (modText) {
                        case "type" -> var.type = mod.ID().getText();
                        case "ext" -> var.ext = unquote(mod.STRING().getText());
                        case "nullable" -> var.setNullable(true);
                        case "array" -> {
                            // Set context to array
                            var.context = EnumsApi.VariableContext.array;
                        }
                        case "parentContext" -> var.parentContext = true;
                        case "sourcing" -> var.setSourcing(EnumsApi.DataSourcing.valueOf(mod.ID().getText()));
                    }
                }
            }
        }

        private ExecContextApiData.ProcessVertex createProcessVertex(String processCode, String internalContextId) {
            return SourceCodeGraphLanguageYaml.createProcessVertex(ids, currId, processCode, internalContextId);
        }

        private void checkProcessCode(String code) {
            if (processCodes.contains(code)) {
                throw new SourceCodeGraphException("564.340 Duplicate process code: " + code);
            }
            processCodes.add(code);
        }

        private void addFinishProcess() {
            ExecContextParams.Process p = new ExecContextParams.Process();
            p.processCode = MH_FINISH_FUNCTION;
            p.processName = MH_FINISH_FUNCTION;
            p.internalContextId = TOP_LEVEL_CONTEXT_ID;
            p.function = new ExecContextParams.FunctionDefinition(
                    MH_FINISH_FUNCTION, null, EnumsApi.FunctionExecContext.internal, EnumsApi.FunctionRefType.code);
            scg.processes.add(p);

            ExecContextApiData.ProcessVertex finishVertex = createProcessVertex(MH_FINISH_FUNCTION, TOP_LEVEL_CONTEXT_ID);
            ExecContextProcessGraphService.addProcessVertexToGraph(scg.processGraph, finishVertex, parentProcesses);
        }


        /**
         * Resolve template parameters ({L}, {L+1}, {L-1}) inside a string literal.
         * This mirrors the logic from resolveIdRef's parameterized branch,
         * but operates on arbitrary string content rather than parsed idPart tokens.
         */
        private String resolveStringTemplateParams(String input) {
            if (loopVariables.isEmpty() && defConstants.isEmpty()) {
                return input;
            }
            StringBuilder sb = new StringBuilder();
            int i = 0;
            while (i < input.length()) {
                if (input.charAt(i) == '$' && i + 1 < input.length() && input.charAt(i + 1) == '{') {
                    // ${name} — def constant reference
                    int closeBrace = input.indexOf('}', i + 2);
                    if (closeBrace > i) {
                        String defName = input.substring(i + 2, closeBrace);
                        String defValue = defConstants.get(defName);
                        if (defValue != null) {
                            sb.append(defValue);
                            i = closeBrace + 1;
                            continue;
                        }
                    }
                } else if (input.charAt(i) == '{') {
                    int closeBrace = input.indexOf('}', i + 1);
                    if (closeBrace > i) {
                        String inside = input.substring(i + 1, closeBrace);
                        String resolved = resolveParamExpression(inside);
                        if (resolved != null) {
                            sb.append(resolved);
                            i = closeBrace + 1;
                            continue;
                        }
                    }
                }
                sb.append(input.charAt(i));
                i++;
            }
            return sb.toString();
        }

        /**
         * Try to resolve a parameter expression like "L", "L+1", "L-1".
         * Returns the resolved string value, or null if the expression doesn't match any loop variable.
         */
        private @Nullable String resolveParamExpression(String expr) {
            // Try direct variable: {L}
            Integer value = loopVariables.get(expr);
            if (value != null) {
                return String.valueOf(value);
            }
            // Try varName+offset or varName-offset
            for (String op : new String[]{"+", "-"}) {
                int opIdx = expr.lastIndexOf(op);
                if (opIdx > 0) {
                    String candidateVar = expr.substring(0, opIdx);
                    String candidateOffset = expr.substring(opIdx + 1);
                    Integer varValue = loopVariables.get(candidateVar);
                    if (varValue != null) {
                        try {
                            int offset = Integer.parseInt(candidateOffset);
                            int result = op.equals("+") ? varValue + offset : varValue - offset;
                            return String.valueOf(result);
                        } catch (NumberFormatException ignored) {}
                    }
                }
            }
            return null;
        }

        // ================= idRef resolution =================

        private String resolveIdRef(MhSourceCodeParser.IdRefContext ctx) {
            StringBuilder sb = new StringBuilder();
            for (MhSourceCodeParser.IdPartContext part : ctx.idPart()) {
                if (part.getChildCount() == 1 && (part.ID() != null || part.keyword() != null)) {
                    // Simple ID or keyword-as-identifier
                    // Check if it's a standalone loop variable (single-part idRef used as an argument)
                    String text = part.getText();
                    if (ctx.idPart().size() == 1 && part.ID() != null) {
                        Integer value = loopVariables.get(text);
                        if (value != null) {
                            sb.append(value);
                            continue;
                        }
                    }
                    sb.append(text);
                } else if (part.DEF_REF() != null) {
                    // ${name} — resolve from defConstants
                    String raw = part.DEF_REF().getText(); // "${name}"
                    String defName = raw.substring(2, raw.length() - 1); // strip ${ and }
                    String defValue = defConstants.get(defName);
                    if (defValue == null) {
                        throw new SourceCodeGraphException("564.390 Undefined def constant: " + defName);
                    }
                    sb.append(defValue);
                } else {
                    // Parameterized: {L}, {L+1}, {L-1}
                    // Note: Due to the lexer treating L-1 or L+1 as a single ID token inside {},
                    // we may need to manually parse the offset from the ID text.
                    TerminalNode idNode = part.ID();
                    if (idNode != null) {
                        String varName = idNode.getText();
                        Integer value = loopVariables.get(varName);
                        if (value != null) {
                            TerminalNode intNode = part.INT();
                            if (intNode != null) {
                                int offset = Integer.parseInt(intNode.getText());
                                if (part.getText().contains("+")) {
                                    sb.append(value + offset);
                                } else if (part.getText().contains("-")) {
                                    sb.append(value - offset);
                                }
                            } else {
                                sb.append(value);
                            }
                        } else {
                            // Try parsing ID as varName+offset or varName-offset
                            // (lexer may tokenize L-1 as single ID "L-1")
                            boolean resolved = false;
                            for (String op : new String[]{"+", "-"}) {
                                int opIdx = varName.lastIndexOf(op);
                                if (opIdx > 0) {
                                    String candidateVar = varName.substring(0, opIdx);
                                    String candidateOffset = varName.substring(opIdx + 1);
                                    Integer varValue = loopVariables.get(candidateVar);
                                    if (varValue != null) {
                                        try {
                                            int offset = Integer.parseInt(candidateOffset);
                                            sb.append(op.equals("+") ? varValue + offset : varValue - offset);
                                            resolved = true;
                                            break;
                                        } catch (NumberFormatException ignored) {}
                                    }
                                }
                            }
                            if (!resolved) {
                                // Unresolved parameter — keep literal text
                                sb.append(part.getText());
                            }
                        }
                    }
                }
            }
            return sb.toString();
        }

        // ================= Condition → SpEL emission =================

        private String emitSpelCondition(MhSourceCodeParser.ConditionExprContext ctx) {
            if (ctx instanceof MhSourceCodeParser.CondGroupedContext gc) {
                return "(" + emitSpelCondition(gc.conditionExpr()) + ")";
            } else if (ctx instanceof MhSourceCodeParser.CondNotContext nc) {
                return "!" + emitSpelCondition(nc.conditionExpr());
            } else if (ctx instanceof MhSourceCodeParser.CondAndContext ac) {
                return emitSpelCondition(ac.conditionExpr(0)) + " && " + emitSpelCondition(ac.conditionExpr(1));
            } else if (ctx instanceof MhSourceCodeParser.CondOrContext oc) {
                return emitSpelCondition(oc.conditionExpr(0)) + " || " + emitSpelCondition(oc.conditionExpr(1));
            } else if (ctx instanceof MhSourceCodeParser.CondTernaryContext tc) {
                return emitSpelCondition(tc.conditionExpr(0)) + " ? " +
                       emitSpelCondition(tc.conditionExpr(1)) + " : " +
                       emitSpelCondition(tc.conditionExpr(2));
            } else if (ctx instanceof MhSourceCodeParser.CondCompareContext cc) {
                return emitCompareExpr(cc.compareExpr());
            } else if (ctx instanceof MhSourceCodeParser.CondBareBooleanContext bb) {
                return resolveIdRef(bb.idRef());
            } else if (ctx instanceof MhSourceCodeParser.CondTrueContext) {
                return "true";
            } else if (ctx instanceof MhSourceCodeParser.CondFalseContext) {
                return "false";
            }
            throw new SourceCodeGraphException("564.360 Unknown condition expression type: " + ctx.getClass().getSimpleName());
        }

        private String emitCompareExpr(MhSourceCodeParser.CompareExprContext ctx) {
            return emitArithmeticExpr(ctx.arithmeticExpr(0)) + " " +
                   ctx.compOp().getText() + " " +
                   emitArithmeticExpr(ctx.arithmeticExpr(1));
        }

        private String emitArithmeticExpr(MhSourceCodeParser.ArithmeticExprContext ctx) {
            if (ctx instanceof MhSourceCodeParser.ArithAddSubContext asc) {
                String op = asc.getChild(1).getText();
                return emitArithmeticExpr(asc.arithmeticExpr(0)) + " " + op + " " + emitArithmeticExpr(asc.arithmeticExpr(1));
            } else if (ctx instanceof MhSourceCodeParser.ArithMulDivModContext mdc) {
                String op = mdc.getChild(1).getText();
                return emitArithmeticExpr(mdc.arithmeticExpr(0)) + " " + op + " " + emitArithmeticExpr(mdc.arithmeticExpr(1));
            } else if (ctx instanceof MhSourceCodeParser.ArithGroupedContext gc) {
                return "(" + emitArithmeticExpr(gc.arithmeticExpr()) + ")";
            } else if (ctx instanceof MhSourceCodeParser.ArithIdRefContext irc) {
                return resolveIdRef(irc.idRef());
            } else if (ctx instanceof MhSourceCodeParser.ArithIntContext ic) {
                return ic.INT().getText();
            } else if (ctx instanceof MhSourceCodeParser.ArithStringContext sc) {
                return sc.STRING().getText();
            }
            throw new SourceCodeGraphException("564.380 Unknown arithmetic expression type: " + ctx.getClass().getSimpleName());
        }

        // ================= Utility =================
    }
}
