package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.TagTreeNode;
import com.oracle.truffle.api.frame.Frame;
import com.oracle.truffle.api.interop.NodeLibrary;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;
import com.relang.ReLangScope;

/** Tag locations are for debugger access only. Durable sites remain compiler-assigned. */
@ExportLibrary(value = NodeLibrary.class, receiverType = TagTreeNode.class)
final class BytecodeScopes {
    @ExportMessage static boolean hasScope(TagTreeNode node, Frame frame) {
        return frame != null && node.getSourceSection() != null;
    }

    @ExportMessage static Object getScope(TagTreeNode node, Frame frame, boolean nodeEnter)
            throws UnsupportedMessageException {
        if (!hasScope(node, frame)) throw UnsupportedMessageException.create();
        var bytecode = node.getBytecodeNode();
        var root = (DurableRoot) bytecode.getBytecodeRootNode();
        // The compiler reserves local zero for the internal dispatch PC.
        return new ReLangScope(root.getName(), root.bindings(node.getSourceSection()),
                index -> bytecode.getLocalValue(node.getEnterBytecodeIndex(), frame, index + 1));
    }
}
