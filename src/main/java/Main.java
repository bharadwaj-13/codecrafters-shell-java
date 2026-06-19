private static List<String> parseArguments(String input) {
    List<String> tokens = new ArrayList<>();
    StringBuilder current = new StringBuilder();

    boolean inSingleQuotes = false;
    boolean inDoubleQuotes = false;
    boolean escaping = false;

    for (int i = 0; i < input.length(); i++) {
        char c = input.charAt(i);

        // Previous character was '\' outside quotes
        if (escaping) {
            current.append(c);
            escaping = false;
            continue;
        }

        // Backslash outside quotes
        if (c == '\\' && !inSingleQuotes && !inDoubleQuotes) {
            escaping = true;
            continue;
        }

        // Single quotes
        if (c == '\'' && !inDoubleQuotes) {
            inSingleQuotes = !inSingleQuotes;
            continue;
        }

        // Double quotes
        if (c == '"' && !inSingleQuotes) {
            inDoubleQuotes = !inDoubleQuotes;
            continue;
        }

        // Token separator
        if (Character.isWhitespace(c)
                && !inSingleQuotes
                && !inDoubleQuotes) {

            if (current.length() > 0) {
                tokens.add(current.toString());
                current.setLength(0);
            }
            continue;
        }

        current.append(c);
    }

    // Trailing backslash
    if (escaping) {
        current.append('\\');
    }

    if (current.length() > 0) {
        tokens.add(current.toString());
    }

    return tokens;
}