package com.example.npjava;

import androidx.annotation.NonNull;
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager;
import io.github.rosemoe.sora.langs.java.JavaLanguage;

public class CustomJavaLanguage extends JavaLanguage {
    private final CustomJavaIncrementalAnalyzeManager manager = new CustomJavaIncrementalAnalyzeManager();
    private final io.github.rosemoe.sora.lang.completion.IdentifierAutoComplete autoComplete;

    public CustomJavaLanguage() {
        String[] keywords = {
                "abstract", "assert", "boolean", "byte", "char", "class", "do",
                "double", "final", "float", "for", "if", "int", "long", "new",
                "public", "private", "protected", "package", "return", "static",
                "short", "super", "switch", "else", "volatile", "synchronized", "strictfp",
                "goto", "continue", "break", "transient", "void", "try", "catch",
                "finally", "while", "case", "default", "const", "enum", "extends",
                "implements", "import", "instanceof", "interface", "native",
                "this", "throw", "throws", "true", "false", "null", "var", "sealed", "permits",
                // Common Java Classes and Methods
                "Scanner", "System", "out", "println", "print", "nextInt", "nextFloat", "nextDouble", 
                "nextLine", "next", "Math", "String", "Integer", "Double", "Float", "Boolean", 
                "ArrayList", "List", "HashMap", "Map", "length", "size", "add", "remove", "get"
        };
        autoComplete = new io.github.rosemoe.sora.lang.completion.IdentifierAutoComplete(keywords);
    }

    @NonNull
    @Override
    public AnalyzeManager getAnalyzeManager() {
        return manager;
    }

    @Override
    public void requireAutoComplete(@NonNull io.github.rosemoe.sora.text.ContentReference content, 
                                    @NonNull io.github.rosemoe.sora.text.CharPosition position, 
                                    @NonNull io.github.rosemoe.sora.lang.completion.CompletionPublisher publisher, 
                                    @NonNull android.os.Bundle extraArguments) {
        var prefix = io.github.rosemoe.sora.lang.completion.CompletionHelper.computePrefix(content, position, io.github.rosemoe.sora.util.MyCharacter::isJavaIdentifierPart);
        final var idt = manager.identifiers;
        if (idt != null) {
            autoComplete.requireAutoComplete(content, position, prefix, publisher, idt);
        }
    }
}
