package com.relang.parser;

import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.List;
import java.util.Map;

import static com.relang.parser.ReLangType.*;
import static com.relang.parser.ReLangTypeChecker.DeclarationKind.RECORD;

/** The linked payments adapter has a closed set of operations and nominal data contracts. */
final class PaymentSignatures {
    static final PaymentSignatures LOCAL = new PaymentSignatures("");
    static final PaymentSignatures LINKED = new PaymentSignatures("payments.");

    private final String prefix;
    final List<FunctionSignature> signatures;

    private PaymentSignatures(String prefix) {
        this.prefix = prefix;
        var result = AwaitableType.primitive(union(List.of(type("Receipt"), type("Declined"))));
        var name = new ParamSignature("name", StringType.INSTANCE, null);
        var order = new ParamSignature("argument", type("Order"), null);
        var transfer = new ParamSignature("argument", type("Transfer"), null);
        var deadline = new ParamSignature("deadline", DurationType.INSTANCE, null);
        signatures = List.of(
                new FunctionSignature("boundAction", List.of(name, order), 2, result, null),
                new FunctionSignature("boundAction", List.of(name, order, deadline), 3, result, null),
                new FunctionSignature("boundAction", List.of(name, transfer), 2, result, null));
    }

    private UserType type(String name) {
        return new UserType(prefix + name);
    }

    boolean owns(FunctionSignature signature) {
        return signatures.stream().anyMatch(candidate -> candidate == signature);
    }

    String action(FunctionSignature signature) {
        return signature.params().get(1).type().equals(type("Order")) ? "payments.charge" : "payments.transfer";
    }

    String incompatibleRecord(String action, Map<String, UserTypeInfo> types) {
        var text = StringType.INSTANCE;
        var amount = IntType.INSTANCE;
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
