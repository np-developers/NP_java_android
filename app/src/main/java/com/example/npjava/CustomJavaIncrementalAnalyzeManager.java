package com.example.npjava;

import io.github.rosemoe.sora.lang.styling.Span;
import io.github.rosemoe.sora.lang.styling.SpanFactory;
import io.github.rosemoe.sora.lang.styling.TextStyle;
import io.github.rosemoe.sora.lang.styling.color.EditorColor;
import io.github.rosemoe.sora.lang.styling.span.SpanClickableUrl;
import io.github.rosemoe.sora.lang.styling.span.SpanExtAttrs;
import io.github.rosemoe.sora.langs.java.JavaIncrementalAnalyzeManager;
import io.github.rosemoe.sora.langs.java.Tokens;
import io.github.rosemoe.sora.langs.java.State;
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme;
import io.github.rosemoe.sora.util.ArrayList;
import androidx.annotation.NonNull;
import java.util.List;

public class CustomJavaIncrementalAnalyzeManager extends JavaIncrementalAnalyzeManager {
    public io.github.rosemoe.sora.lang.completion.IdentifierAutoComplete.SyncIdentifiers identifiers = new io.github.rosemoe.sora.lang.completion.IdentifierAutoComplete.SyncIdentifiers();

    @Override
    public void onAddState(io.github.rosemoe.sora.langs.java.State state) {
        if (state.identifiers != null) {
            for (String identifier : state.identifiers) {
                identifiers.identifierIncrease(identifier);
            }
        }
    }

    @Override
    public void onAbandonState(io.github.rosemoe.sora.langs.java.State state) {
        if (state.identifiers != null) {
            for (String identifier : state.identifiers) {
                identifiers.identifierDecrease(identifier);
            }
        }
    }

    @Override
    public void reset(@NonNull io.github.rosemoe.sora.text.ContentReference content, @NonNull android.os.Bundle extraArguments) {
        super.reset(content, extraArguments);
        identifiers.clear();
    }

    @Override
    public List<Span> generateSpansForLine(LineTokenizeResult<State, HighlightToken> lineResult) {
        var spans = new ArrayList<Span>();
        var tokens = lineResult.tokens;
        Tokens previous = Tokens.UNKNOWN;
        boolean classNamePrevious = false;
        
        for (int i = 0; i < tokens.size(); i++) {
            var tokenRecord = tokens.get(i);
            var token = tokenRecord.token;
            int offset = tokenRecord.offset;
            Span span;
            
            switch (token) {
                case WHITESPACE:
                case NEWLINE:
                    span = SpanFactory.obtain(offset, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL));
                    break;
                case CHARACTER_LITERAL:
                case FLOATING_POINT_LITERAL:
                case INTEGER_LITERAL:
                case STRING:
                    classNamePrevious = false;
                    span = SpanFactory.obtain(offset, TextStyle.makeStyle(EditorColorScheme.LITERAL, true));
                    break;
                case INT:
                case LONG:
                case BOOLEAN:
                case BYTE:
                case CHAR:
                case FLOAT:
                case DOUBLE:
                case SHORT:
                case VOID:
                case VAR:
                    classNamePrevious = true;
                    span = SpanFactory.obtain(offset, TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, true, false, false));
                    break;
                case ABSTRACT:
                case ASSERT:
                case CLASS:
                case DO:
                case FINAL:
                case FOR:
                case IF:
                case NEW:
                case PUBLIC:
                case PRIVATE:
                case PROTECTED:
                case PACKAGE:
                case RETURN:
                case STATIC:
                case SUPER:
                case SWITCH:
                case ELSE:
                case VOLATILE:
                case SYNCHRONIZED:
                case STRICTFP:
                case GOTO:
                case CONTINUE:
                case BREAK:
                case TRANSIENT:
                case TRY:
                case CATCH:
                case FINALLY:
                case WHILE:
                case CASE:
                case DEFAULT:
                case CONST:
                case ENUM:
                case EXTENDS:
                case IMPLEMENTS:
                case IMPORT:
                case INSTANCEOF:
                case INTERFACE:
                case NATIVE:
                case THIS:
                case THROW:
                case THROWS:
                case TRUE:
                case FALSE:
                case NULL:
                case SEALED:
                case PERMITS:
                    classNamePrevious = false;
                    span = SpanFactory.obtain(offset, TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, true, false, false));
                    break;
                case LINE_COMMENT:
                case LONG_COMMENT_COMPLETE:
                case LONG_COMMENT_INCOMPLETE:
                    span = SpanFactory.obtain(offset, TextStyle.makeStyle(EditorColorScheme.COMMENT, 0, false, true, false, true));
                    break;
                case IDENTIFIER: {
                    int type = EditorColorScheme.IDENTIFIER_NAME;
                    if (classNamePrevious) {
                        type = EditorColorScheme.IDENTIFIER_VAR;
                        
                        // Heuristic for variable list: int a, b, c;
                        Tokens next = peekNextRealToken(tokens, i);
                        if (next == Tokens.COMMA) {
                            classNamePrevious = true; 
                        } else {
                            classNamePrevious = false;
                        }
                    } else {
                        if (previous == Tokens.AT) {
                            type = EditorColorScheme.ANNOTATION;
                        } else {
                            Tokens next = peekNextRealToken(tokens, i);
                            if (next == Tokens.LPAREN) {
                                // Constructor call: new MyClass() -> MyClass is IDENTIFIER_NAME
                                if (previous == Tokens.NEW) {
                                    type = EditorColorScheme.IDENTIFIER_NAME;
                                } else {
                                    type = EditorColorScheme.FUNCTION_NAME;
                                }
                            } else {
                                classNamePrevious = true;
                            }
                        }
                    }
                    span = SpanFactory.obtain(offset, TextStyle.makeStyle(type));
                    break;
                }
                case COMMA:
                    // If we just had a variable, a comma means another variable might follow
                    // But we handle this in the IDENTIFIER case now to be safer.
                    span = SpanFactory.obtain(offset, EditorColorScheme.OPERATOR);
                    break;
                default:
                    if (token == Tokens.LBRACK || (token == Tokens.RBRACK && previous == Tokens.LBRACK)) {
                        span = SpanFactory.obtain(offset, EditorColorScheme.OPERATOR);
                        break;
                    }
                    classNamePrevious = false;
                    span = SpanFactory.obtain(offset, EditorColorScheme.OPERATOR);
            }
            
            switch (token) {
                case LINE_COMMENT:
                case LONG_COMMENT_COMPLETE:
                case LONG_COMMENT_INCOMPLETE:
                case WHITESPACE:
                case NEWLINE:
                    break;
                default:
                    previous = token;
            }
            
            if (tokenRecord.url != null) {
                span.setSpanExt(SpanExtAttrs.EXT_INTERACTION_INFO, new SpanClickableUrl(tokenRecord.url));
                span.setUnderlineColor(new EditorColor(span.getForegroundColorId()));
            }
            spans.add(span);
        }
        return spans;
    }
    
    private Tokens peekNextRealToken(List<HighlightToken> tokens, int currentIndex) {
        for (int j = currentIndex + 1; j < tokens.size(); j++) {
            Tokens t = tokens.get(j).token;
            if (t != Tokens.WHITESPACE && t != Tokens.NEWLINE && 
                t != Tokens.LINE_COMMENT && t != Tokens.LONG_COMMENT_COMPLETE && 
                t != Tokens.LONG_COMMENT_INCOMPLETE) {
                return t;
            }
        }
        return Tokens.UNKNOWN;
    }
}
