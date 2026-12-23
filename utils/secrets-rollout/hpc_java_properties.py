"""Read a .properties file exactly as java.util.Properties.load(InputStream) does, which is how
Spring loads the hpc-server properties files: ISO-8859-1 bytes, comments, line continuations,
key/value separators and escapes resolve to the same keys and values the app sees.

Python 3.6+ standard library only.
"""

# The characters Properties treats as whitespace.
_WHITESPACE = " \t\f"

# The escapes Properties translates (any other escaped character stands for itself).
_ESCAPES = {"t": "\t", "r": "\r", "n": "\n", "f": "\f"}


class PropertiesError(Exception):
    """A file Properties.load would reject (a malformed \\uXXXX escape)."""


def load(path):
    """Load a properties file. Raises OSError if it can't be read, PropertiesError if malformed.
    Later duplicates win, as in Properties."""
    with open(path, "rb") as f:
        return loads(f.read().decode("iso-8859-1"))


def loads(text):
    """Parse properties text (already decoded from ISO-8859-1) into a dict."""
    properties = {}
    for line in _logical_lines(text):
        key, value = _split(line)
        properties[_unescape(key)] = _unescape(value)
    return properties


def _logical_lines(text):
    """Yield the logical lines: comments and blank lines dropped, continued lines joined.

    As in Properties' LineReader, each natural line's leading whitespace is skipped; while the
    logical line is still empty (e.g. after a lone backslash line) a blank, '#' or '!' line is
    skipped as at the start of a line; once it has content, an empty line ends it."""
    natural = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    line = ""
    for raw in natural:
        part = raw.lstrip(_WHITESPACE)
        if not line:
            if not part or part[0] in "#!":
                continue
            line = part
        elif not part:
            yield line
            line = ""
            continue
        else:
            line += part
        if _ends_with_odd_backslashes(line):
            line = line[:-1]
        else:
            yield line
            line = ""
    if line:
        yield line


def _ends_with_odd_backslashes(line):
    """Tell whether a line ends with an odd number of backslashes (a continuation)."""
    count = len(line) - len(line.rstrip("\\"))
    return count % 2 == 1


def _split(line):
    """Split a logical line into the raw key and value, as Properties.load0 does."""
    key_end = len(line)
    value_start = len(line)
    has_separator = False
    preceding_backslash = False
    for position, char in enumerate(line):
        if char in "=:" and not preceding_backslash:
            key_end, value_start, has_separator = position, position + 1, True
            break
        if char in _WHITESPACE and not preceding_backslash:
            key_end, value_start = position, position + 1
            break
        preceding_backslash = not preceding_backslash if char == "\\" else False
    while value_start < len(line):
        char = line[value_start]
        if char not in _WHITESPACE:
            if not has_separator and char in "=:":
                has_separator = True
            else:
                break
        value_start += 1
    return line[:key_end], line[value_start:]


def _unescape(text):
    """Resolve the escapes of a key or value, as Properties.loadConvert does."""
    result = []
    position = 0
    while position < len(text):
        char = text[position]
        position += 1
        if char != "\\" or position >= len(text):
            result.append(char)
            continue
        char = text[position]
        position += 1
        if char == "u":
            digits = text[position:position + 4]
            if len(digits) != 4 or any(d not in "0123456789abcdefABCDEF" for d in digits):
                raise PropertiesError("Malformed \\uxxxx encoding")
            result.append(chr(int(digits, 16)))
            position += 4
        else:
            result.append(_ESCAPES.get(char, char))
    # Java strings are UTF-16: a \uD83D\uDD12 pair is one character. Lone surrogates are kept.
    return "".join(result).encode("utf-16-le", "surrogatepass").decode("utf-16-le", "surrogatepass")
