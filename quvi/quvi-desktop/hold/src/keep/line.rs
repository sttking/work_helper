//! A command line of its arguments, as the C runtime takes them apart again.

pub fn of(args: &[String]) -> String {
    args.iter().map(|a| quoted(a)).collect::<Vec<_>>().join(" ")
}

fn quoted(a: &str) -> String {
    if !a.is_empty() && !a.contains([' ', '\t', '\n', '\u{b}', '"']) {
        return a.into();
    }
    let mut out = String::from("\"");
    let mut slashes = 0;
    for c in a.chars() {
        match c {
            '\\' => slashes += 1,
            // Backslashes count double only before a quote.
            '"' => {
                out.extend(std::iter::repeat_n('\\', slashes + 1));
                slashes = 0;
            }
            _ => slashes = 0,
        }
        out.push(c);
    }
    out.extend(std::iter::repeat_n('\\', slashes));
    out.push('"');
    out
}

#[cfg(test)]
mod tests {
    use super::of;

    #[test]
    fn each_argument_is_one_again() {
        let line = |a: &[&str]| of(&a.iter().map(|s| s.to_string()).collect::<Vec<_>>());
        assert_eq!(line(&[r"C:\Windows\powershell.exe", "-Command", "a b\nc"]), "C:\\Windows\\powershell.exe -Command \"a b\nc\"");
        assert_eq!(line(&["say \"it\"", "", r"a\b", r"c d\"]), r#""say \"it\"" "" a\b "c d\\""#);
        assert_eq!(line(&[r#"x\" y"#]), r#""x\\\" y""#);
    }
}
