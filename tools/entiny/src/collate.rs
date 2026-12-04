use std::cmp::Ordering;

fn weight(c: char) -> u32 {
    match c {
        '_' => 1,
        '-' => 2,
        '.' => 3,
        '$' => 4,
        '0'..='9' => 10 + c as u32 - '0' as u32,
        'a'..='z' | 'A'..='Z' => 100 + c.to_ascii_lowercase() as u32 - 'a' as u32,
        _ => 1000 + c as u32,
    }
}

// entiny: javascript localeCompare for identifiers, where case only breaks a tie and lowercase goes first
pub fn locale(a: &str, b: &str) -> Ordering {
    a.chars()
        .map(weight)
        .cmp(b.chars().map(weight))
        .then_with(|| {
            a.chars()
                .map(|c| c.is_ascii_uppercase())
                .cmp(b.chars().map(|c| c.is_ascii_uppercase()))
        })
}
