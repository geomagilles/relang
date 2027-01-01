package com.relang.parser;

import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.List;
import java.util.Map;

import static com.relang.parser.ReLangType.*;
import static com.relang.parser.ReLangTypeChecker.DeclarationKind.RECORD;

/** Closed operations and nominal data contracts of the linked adapters. */
final class BoundActionSignatures {
    static final BoundActionSignatures LOCAL = new BoundActionSignatures(false);
    static final BoundActionSignatures LINKED = new BoundActionSignatures(true);

    private final String prefix;
    private final String response;
    final List<FunctionSignature> signatures;

    private BoundActionSignatures(boolean linked) {
        prefix = linked ? "payments." : "";
        response = linked ? "http.HttpResponse" : "HttpResponse";
        var result = AwaitableType.primitive(union(List.of(type("Receipt"), type("Declined"))));
        var name = new ParamSignature("name", StringType.INSTANCE, null);
        var order = new ParamSignature("argument", type("Order"), null);
        var transfer = new ParamSignature("argument", type("Transfer"), null);
        var deadline = new ParamSignature("deadline", DurationType.INSTANCE, null);
        var url = new ParamSignature("argument", StringType.INSTANCE, null);
        signatures = List.of(
                new FunctionSignature("boundAction", List.of(name, order), 2, result, null),
                new FunctionSignature("boundAction", List.of(name, order, deadline), 3, result, null),
                new FunctionSignature("boundAction", List.of(name, transfer), 2, result, null),
                new FunctionSignature("boundAction", List.of(name, url), 2,
                        AwaitableType.primitive(new UserType(response)), null));
    }

    private UserType type(String name) {
        return new UserType(prefix + name);
    }

    boolean owns(FunctionSignature signature) {
        return signatures.stream().anyMatch(candidate -> candidate == signature);
    }

    String action(FunctionSignature signature) {
        var argument = signature.params().get(1).type();
        if (argument instanceof StringType) return "http.get";
        return argument.equals(type("Order")) ? "payments.charge" : "payments.transfer";
    }

    String incompatibleRecord(String action, Map<String, UserTypeInfo> types) {
        var text = StringType.INSTANCE;
        var amount = IntType.INSTANCE;
        if (action.equals("http.get")) {
            var record = types.get(response);
            return record != null && record.kind() == RECORD && record.fields().equals(Map.of(
                    "status", amount, "statusText", text, "headers", JsonType.INSTANCE, "body", BytesType.INSTANCE))
                    ? null : "HttpResponse";
        }
        if (!matches(types, "Receipt", Map.of("id", text))) return "Receipt";
        if (!matches(types, "Declined", Map.of("reason", text))) return "Declined";
        if (action.equals("payments.charge")) {
            return matches(types, "Order", Map.of("id", text, "total", amount)) ? null : "Order";
        }
        if (!matches(types, "AccountId", Map.of("id", text))) return "AccountId";
        var sender = type("AccountId");
        for (var recipient : List.of("AccountId", "PaymentId")) {
            if (matches(types, "Transfer", Map.of("sender", sender, "amount", amount, "recipient", type(recipient)))) {
                return matches(types, recipient, Map.of("id", text)) ? null : recipient;
            }
        }
        return "Transfer";
    }

    private boolean matches(Map<String, UserTypeInfo> types, String name, Map<String, ReLangType> fields) {
        var declaration = types.get(prefix + name);
        return declaration != null && declaration.kind() == RECORD && declaration.fields().equals(fields);
    }
}
