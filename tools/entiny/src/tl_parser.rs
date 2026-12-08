use crate::Result;
use indexmap::IndexSet;
use regex::Regex;

pub struct Field {
    pub name: String,
    pub java: String,
    pub custom: bool,
}

#[derive(Default)]
pub struct Class {
    pub container: String,
    pub nested: bool,
    pub name: String,
    pub super_name: Option<String>,
    pub is_abstract: bool,
    pub constructor: Option<String>,
    pub fields: Vec<Field>,
    pub required: IndexSet<String>,
    pub serialize_body: Option<String>,
    pub response: Option<String>,
    pub response_vector: bool,
    pub line: usize,
}

pub struct Warning {
    pub file: String,
    pub line: usize,
    pub message: String,
}

pub struct Parser {
    class: Regex,
    field: Regex,
    constructor: Regex,
    vector: Regex,
    vector_type: Regex,
    primitive_vector: Regex,
    scalar: Regex,
    statement: Regex,
    assignment: Regex,
    abstract_word: Regex,
    public: Regex,
    public_other: Regex,
    reads: Regex,
    writes: Regex,
    responds: Regex,
}

struct Cursor<'a> {
    src: &'a [u8],
    i: usize,
    line: usize,
}

impl Cursor<'_> {
    fn trivia(&self) -> bool {
        match self.src[self.i] {
            b'"' | b'\'' => true,
            b'/' => matches!(self.src.get(self.i + 1), Some(b'/' | b'*')),
            _ => false,
        }
    }

    // entiny: returns the text of a line comment, everything else is just skipped
    fn skip(&mut self) -> Option<String> {
        let src = self.src;
        let first = src[self.i];
        let next = src.get(self.i + 1).copied();
        if first == b'/' && next == Some(b'/') {
            let stop = find(src, self.i, b"\n").unwrap_or(src.len());
            let text = lossy(&src[self.i..stop]);
            self.i = stop;
            return Some(text);
        }
        if first == b'/' && next == Some(b'*') {
            let stop = find(src, self.i + 2, b"*/").map_or(src.len(), |end| end + 2);
            self.line += src[self.i..stop].iter().filter(|b| **b == b'\n').count();
            self.i = stop;
            return None;
        }
        self.i += 1;
        while self.i < src.len() {
            if src[self.i] == b'\\' {
                self.i += 2;
                continue;
            }
            if src[self.i] == first {
                self.i += 1;
                break;
            }
            if src[self.i] == b'\n' {
                self.line += 1;
            }
            self.i += 1;
        }
        None
    }

    fn block(&mut self) -> String {
        let start = self.i;
        let mut depth = 0i64;
        while self.i < self.src.len() {
            if self.trivia() {
                self.skip();
                continue;
            }
            match self.src[self.i] {
                b'\n' => self.line += 1,
                b'{' => depth += 1,
                b'}' => {
                    depth -= 1;
                    if depth == 0 {
                        self.i += 1;
                        return lossy(&self.src[start..self.i]);
                    }
                }
                _ => {}
            }
            self.i += 1;
        }
        lossy(&self.src[start..])
    }
}

fn find(src: &[u8], from: usize, needle: &[u8]) -> Option<usize> {
    src.get(from..)?
        .windows(needle.len())
        .position(|window| window == needle)
        .map(|at| at + from)
}

fn lossy(bytes: &[u8]) -> String {
    String::from_utf8_lossy(bytes).into_owned()
}

fn collapse(text: &str) -> String {
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

impl Parser {
    pub fn new() -> Result<Self> {
        let annotation = r"(?:@(?-u:\w)+(?:\([^)]*\))?\s+)*";
        let field = format!(
            r"^\s*{annotation}public\s+{annotation}(?:final\s+{annotation})?((?-u:[\w.$])+(?:<.*>)?(?:\[\])*)\s+((?-u:\w)+(?:\s*,\s*(?-u:\w)+)*)$"
        );
        Ok(Self {
            class: Regex::new(
                r"(?-u:\b)(?:class|interface|enum)\s+((?-u:\w)+)(?:\s*<[^>]*>)?(?:\s+extends\s+((?-u:[\w.$])+)(?:\s*<\s*((?-u:[\w.$])+)\s*>)?)?",
            )?,
            field: Regex::new(&field)?,
            constructor: Regex::new(
                r"^public (?:static final|final static|static) int constructor = (0[xX][0-9a-fA-F]+|-?(?-u:\d)+)",
            )?,
            vector: Regex::new(r"return\s+Vector\.(?:TLDeserialize|deserialize)\s*\(")?,
            vector_type: Regex::new(r"^((?-u:[\w.$])+)::TLdeserialize")?,
            primitive_vector: Regex::new(r"return\s+Vector\.TLDeserialize(Int|Long|String)\s*\(")?,
            scalar: Regex::new(
                r"return\s+((?-u:[\w.$])+)\.TLdeserialize\s*\(",
            )?,
            statement: Regex::new(
                r"^(?:if|else|for|while|do|switch|return|case|final|int|long|short|byte|float|double|boolean|char|String|var|new)$",
            )?,
            assignment: Regex::new(r"^\s*((?-u:\w)+)\s*=[^=]")?,
            abstract_word: Regex::new(r"(?-u:\b)abstract(?-u:\b)")?,
            public: Regex::new(r"^public\s")?,
            public_other: Regex::new(r"^public\s+(?:static|abstract|native)(?-u:\b)")?,
            reads: Regex::new(r"(?-u:\b)readParams\s*\(\s*InputSerializedData(?-u:\b)")?,
            writes: Regex::new(r"(?-u:\b)serializeToStream\s*\(\s*OutputSerializedData(?-u:\b)")?,
            responds: Regex::new(
                r"(?-u:\b)deserializeResponse\s*\(\s*InputSerializedData(?-u:\b)",
            )?,
        })
    }

    // entiny: stands in for the lazy `[^;]*?(?<!::)\b` of the typescript pattern, which regex cannot say
    fn vector_response(&self, body: &str) -> Option<String> {
        if let Some(found) = self.primitive_vector.captures(body) {
            return Some(found[1].to_owned());
        }
        let bytes = body.as_bytes();
        let word = |b: u8| b.is_ascii_alphanumeric() || b == b'_';
        let mut from = 0;
        while let Some(found) = self.vector.find_at(body, from) {
            let mut at = found.end();
            while at < bytes.len() {
                let boundary = word(bytes[at - 1]) != word(bytes[at]);
                if boundary
                    && !bytes[..at].ends_with(b"::")
                    && body.is_char_boundary(at)
                    && let Some(name) = self.vector_type.captures(&body[at..])
                {
                    return Some(name[1].to_owned());
                }
                if bytes[at] == b';' {
                    break;
                }
                at += 1;
            }
            from = found.start() + 1;
        }
        None
    }

    fn required_fields(&self, body: &str) -> IndexSet<String> {
        let mut out = IndexSet::new();
        let mut cursor = Cursor {
            src: body.as_bytes(),
            i: 0,
            line: 0,
        };
        let mut depth = 0i64;
        let mut statement = Vec::new();
        while cursor.i < cursor.src.len() {
            if cursor.trivia() {
                cursor.skip();
                continue;
            }
            match cursor.src[cursor.i] {
                b'{' => {
                    depth += 1;
                    statement.clear();
                }
                b'}' => {
                    depth -= 1;
                    statement.clear();
                }
                b';' => {
                    if depth == 1
                        && let Some(found) = self.assignment.captures(&lossy(&statement))
                        && !self.statement.is_match(&found[1])
                    {
                        out.insert(found[1].to_owned());
                    }
                    statement.clear();
                }
                other => statement.push(other),
            }
            cursor.i += 1;
        }
        out
    }

    pub fn parse(
        &self,
        src: &str,
        container: &str,
        file: &str,
        warnings: &mut Vec<Warning>,
    ) -> Vec<Class> {
        let mut out: Vec<Class> = Vec::new();
        let mut cursor = Cursor {
            src: src.as_bytes(),
            i: 0,
            line: 1,
        };
        let mut stack: Vec<usize> = Vec::new();
        let mut buffer: Vec<u8> = Vec::new();
        let mut buffer_line = 1;
        let mut comment: Option<String> = None;

        while cursor.i < cursor.src.len() {
            if cursor.trivia() {
                if let Some(text) = cursor.skip() {
                    comment = Some(text);
                }
                continue;
            }
            let current = cursor.src[cursor.i];
            if current == b'\n' {
                cursor.line += 1;
            }
            match current {
                b'{' => {
                    let text = lossy(&buffer);
                    let declaration = if text.contains('(') {
                        None
                    } else {
                        self.class.captures(&text)
                    };
                    if let Some(found) = declaration {
                        let super_name = found.get(2).map(|m| m.as_str().to_owned());
                        let response = if super_name.as_deref() == Some("TLMethod") {
                            found.get(3).map(|m| m.as_str().to_owned())
                        } else {
                            None
                        };
                        out.push(Class {
                            container: container.to_owned(),
                            nested: !stack.is_empty(),
                            name: found[1].to_owned(),
                            super_name,
                            is_abstract: self.abstract_word.is_match(&text),
                            response,
                            line: buffer_line,
                            ..Class::default()
                        });
                        stack.push(out.len() - 1);
                        cursor.i += 1;
                    } else {
                        let signature = collapse(&text);
                        let body = cursor.block();
                        if let Some(owner) = stack.last().map(|i| &mut out[*i]) {
                            if self.reads.is_match(&signature) {
                                owner.required = self.required_fields(&body);
                            } else if self.writes.is_match(&signature) {
                                owner.serialize_body = Some(body);
                            } else if self.responds.is_match(&signature) {
                                if let Some(name) = self.vector_response(&body) {
                                    owner.response = Some(name);
                                    owner.response_vector = true;
                                } else if let Some(found) = self.scalar.captures(&body) {
                                    owner.response = Some(found[1].to_owned());
                                }
                            }
                        }
                    }
                }
                b'}' => {
                    stack.pop();
                    cursor.i += 1;
                }
                b';' => {
                    if let Some(owner) = stack.last().map(|i| &mut out[*i]) {
                        let end = find(cursor.src, cursor.i, b"\n").unwrap_or(cursor.src.len());
                        let rest = lossy(&cursor.src[cursor.i + 1..end.max(cursor.i + 1)]);
                        let trailing = match rest.find("//") {
                            Some(at) => Some(rest[at..].to_owned()),
                            None => comment.clone(),
                        };
                        let text = lossy(&buffer);
                        let declaration = collapse(&text);
                        let head = collapse(text.split('=').next().unwrap_or(""));
                        if let Some(found) = self.constructor.captures(&declaration) {
                            owner.constructor = Some(found[1].to_owned());
                        } else if let Some(found) = self.field.captures(&head) {
                            let custom = trailing.is_some_and(|t| t.contains("custom"));
                            for name in found[2].split(',') {
                                owner.fields.push(Field {
                                    name: name.trim().to_owned(),
                                    java: found[1].to_owned(),
                                    custom,
                                });
                            }
                        } else if self.public.is_match(&head) && !self.public_other.is_match(&head)
                        {
                            warnings.push(Warning {
                                file: file.to_owned(),
                                line: buffer_line,
                                message: format!("unparsed public member: {head}"),
                            });
                        }
                    }
                    cursor.i += 1;
                }
                other => {
                    buffer.push(other);
                    cursor.i += 1;
                    continue;
                }
            }
            buffer.clear();
            buffer_line = cursor.line;
            comment = None;
        }

        if !stack.is_empty() {
            warnings.push(Warning {
                file: file.to_owned(),
                line: cursor.line,
                message: format!("unbalanced braces, {} class(es) left open", stack.len()),
            });
        }
        out
    }
}
