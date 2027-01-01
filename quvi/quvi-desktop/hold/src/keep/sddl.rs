//! What a blocked folder's permissions become so that a command's own token is let in nowhere (PCU-I12), as text the system
//! reads and writes. Pure: `mod.rs` asks the system.
//!
//! A command runs without the group LOCAL, which every sign-in at the PC has. Each entry that would let the person in is
//! given the condition that the token has it, or one of the groups of a sign-in from the network, of a scheduled task or of a
//! service: only the marked token has none of them.

const LOCAL: &str = "S-1-2-0";
const NETWORK: &str = "S-1-5-2";
const BATCH: &str = "S-1-5-3";
const SERVICE: &str = "S-1-5-6";

/// The two conditions, spelled as the system spells them back.
pub struct Conditions {
    pub own: String,
    pub others: String,
}

fn signed_in() -> String {
    format!("Member_of_Any {{SID({LOCAL}), SID({NETWORK}), SID({BATCH}), SID({SERVICE})}}")
}

/// One text with both conditions, for the system to spell.
pub fn sample(me: &str) -> String {
    format!("D:P(XA;;FA;;;{me};({}))(XA;;FA;;;{me};(({}) || (Not_Member_of {{SID({me})}})))", signed_in(), signed_in())
}

impl Conditions {
    pub fn of(sample: &str) -> Option<Conditions> {
        let list = List::of(sample)?;
        match list.entries.as_slice() {
            [a, b] => Some(Conditions { own: a.condition.clone()?, others: b.condition.clone()? }),
            _ => None,
        }
    }
}

#[derive(Clone, Debug, PartialEq)]
struct Entry {
    kind: String,
    flags: String,
    rights: String,
    who: String,
    condition: Option<String>,
    raw: String,
}

impl Entry {
    fn inherited(&self) -> bool {
        self.pairs().any(|f| f == "ID")
    }

    /// Only for what is made inside, and not for the folder itself.
    fn only_below(&self) -> bool {
        self.pairs().any(|f| f == "IO")
    }

    fn pairs(&self) -> impl Iterator<Item = &str> {
        self.flags.as_bytes().chunks(2).filter_map(|c| std::str::from_utf8(c).ok())
    }

    fn own_flags(&self) -> String {
        self.pairs().filter(|f| *f != "ID").collect()
    }
}

#[derive(Debug)]
struct List {
    protected: bool,
    entries: Vec<Entry>,
}

impl List {
    /// None for a text that is not a whole list, such as the one of a file that has no list and is open to everybody.
    fn of(sddl: &str) -> Option<List> {
        let rest = sddl.strip_prefix("D:")?;
        let head = rest.find('(').unwrap_or(rest.len());
        let (flags, mut rest) = rest.split_at(head);
        if !flags.replace("AI", "").replace("AR", "").replace('P', "").is_empty() {
            return None;
        }
        let mut entries = Vec::new();
        while !rest.is_empty() {
            let end = closing(rest)?;
            entries.push(entry(&rest[..=end])?);
            rest = &rest[end + 1..];
        }
        Some(List { protected: flags.contains('P'), entries })
    }
}

/// Where the bracket that `s` starts with is closed.
fn closing(s: &str) -> Option<usize> {
    let (mut depth, mut quoted) = (0, false);
    for (i, c) in s.char_indices() {
        match c {
            '"' => quoted = !quoted,
            '(' if !quoted => depth += 1,
            ')' if !quoted => {
                depth -= 1;
                if depth == 0 {
                    return Some(i);
                }
            }
            _ if depth == 0 => return None,
            _ => {}
        }
    }
    None
}

fn entry(raw: &str) -> Option<Entry> {
    let mut parts = raw.strip_prefix('(')?.strip_suffix(')')?.splitn(7, ';');
    let mut next = || parts.next().map(str::to_string);
    let (kind, flags, rights, _object, _inherits, who) = (next()?, next()?, next()?, next()?, next()?, next()?);
    Some(Entry { kind, flags, rights, who, condition: next(), raw: raw.into() })
}

/// The person, the owner of a file, and who makes one: the entries that let the person in as themselves.
fn personal(who: &str, me: &str) -> bool {
    who == me || matches!(who, "CO" | "OW" | "LA")
}

fn denies(kind: &str) -> bool {
    matches!(kind, "D" | "XD" | "OD")
}

fn condition<'a>(who: &str, me: &str, c: &'a Conditions) -> &'a str {
    if personal(who, me) { &c.own } else { &c.others }
}

/// Whether nothing in the list lets a marked token in. The owner of a file may always change its list, unless an entry for
/// the owner says less: so one has to stand.
pub fn closed(sddl: &str, me: &str, c: &Conditions) -> bool {
    let Some(list) = List::of(sddl) else { return false };
    list.entries.iter().all(|e| denies(&e.kind) || e.kind == "A" && e.who == "SY" || conditioned(e, me, c))
        && list.entries.iter().any(|e| e.who == "OW" && !e.only_below() && conditioned(e, me, c))
}

fn conditioned(e: &Entry, me: &str, c: &Conditions) -> bool {
    e.kind == "XA" && e.condition.as_deref() == Some(condition(&e.who, me, c))
}

/// The list that closes it. `all`: with what it inherits, as its own and cut off from above. Otherwise its own entries only,
/// and what it inherits comes from a folder that is closed. None when an entry has a condition of somebody else's, which cannot
/// be kept and closed as well.
pub fn close(sddl: &str, me: &str, c: &Conditions, folder: bool, all: bool) -> Option<String> {
    // No list at all lets everybody in.
    let list = List::of(sddl).or_else(|| sddl.contains("NO_ACCESS_CONTROL").then(|| List::of("D:P(A;OICI;FA;;;WD)")).flatten())?;
    let all = all || list.protected;
    let mut out = String::from(if all { "D:P" } else { "D:" });
    for e in list.entries.iter().filter(|e| (all || !e.inherited()) && e.who != "OW") {
        let flags = e.own_flags();
        out += &match e.kind.as_str() {
            "A" if e.who != "SY" => format!("(XA;{flags};{};;;{};{})", e.rights, e.who, condition(&e.who, me, c)),
            "A" | "D" => format!("({};{flags};{};;;{})", e.kind, e.rights, e.who),
            _ if conditioned(e, me, c) => format!("(XA;{flags};{};;;{};{})", e.rights, e.who, condition(&e.who, me, c)),
            _ if denies(&e.kind) && !e.inherited() => e.raw.clone(),
            _ => return None,
        };
    }
    out += &format!("(XA;{};FA;;;OW;{})", if folder { "OICI" } else { "" }, c.own);
    Some(out)
}

/// Whether it takes nothing from above.
pub fn cut_off(sddl: &str) -> bool {
    List::of(sddl).is_some_and(|l| l.protected)
}

/// Whether an entry of its own, not one from above, is one of ours.
pub fn ours(sddl: &str, me: &str, c: &Conditions) -> bool {
    List::of(sddl).is_some_and(|l| l.entries.iter().any(|e| !e.inherited() && conditioned(e, me, c)))
}

/// The list without what [`close`] put there, and whether it stays cut off from above. What it inherits is left out: the system gives it anew.
pub fn open(sddl: &str, me: &str, c: &Conditions) -> Option<(String, bool)> {
    let list = List::of(sddl)?;
    let mut out = String::from(if list.protected { "D:P" } else { "D:" });
    for e in list.entries.iter().filter(|e| !e.inherited()) {
        if !conditioned(e, me, c) {
            out += &e.raw;
        } else if e.who != "OW" {
            out += &format!("(A;{};{};;;{})", e.flags, e.rights, e.who);
        }
    }
    Some((out, list.protected))
}

#[cfg(test)]
mod tests {
    use super::*;

    const ME: &str = "S-1-5-21-1-2-3-1001";

    fn c() -> Conditions {
        Conditions::of(&sample(ME)).unwrap()
    }

    const FOLDER: &str = "D:AI(D;ID;WP;;;WD)(A;ID;FA;;;BA)(A;OICIIOID;GA;;;BA)(A;OICIID;FA;;;SY)(A;OICIID;0x1200a9;;;BU)(A;ID;0x1301bf;;;AU)(A;OICIIOID;SDGXGWGR;;;CO)(A;OICIID;FA;;;S-1-5-21-1-2-3-1001)";

    #[test]
    fn a_folder_is_closed_with_what_it_inherits_and_keeps_every_right() {
        let c = c();
        let now = close(FOLDER, ME, &c, true, true).unwrap();
        assert!(now.starts_with("D:P(D;;WP;;;WD)"));
        assert!(now.contains(&format!("(XA;OICI;0x1200a9;;;BU;{})", c.others)));
        assert!(now.contains(&format!("(XA;OICIIO;SDGXGWGR;;;CO;{})", c.own)));
        assert!(now.contains(&format!("(XA;OICI;FA;;;{ME};{})", c.own)));
        assert!(now.contains("(A;OICI;FA;;;SY)"));
        assert!(!closed(FOLDER, ME, &c) && closed(&now, ME, &c));
        assert_eq!(close(&now, ME, &c, true, true).as_deref(), Some(now.as_str()), "closing twice changes nothing");
    }

    #[test]
    fn a_file_inside_keeps_what_comes_from_above_apart_from_its_own() {
        let c = c();
        let moved = format!("D:AI(A;;FR;;;WD)(A;ID;FA;;;{ME})");
        assert!(!closed(&moved, ME, &c));
        let now = close(&moved, ME, &c, false, false).unwrap();
        assert_eq!(now, format!("D:(XA;;FR;;;WD;{})(XA;;FA;;;OW;{})", c.others, c.own));
        let own = format!("D:PAI(A;;FA;;;{ME})");
        assert!(close(&own, ME, &c, false, false).unwrap().starts_with("D:P(XA;"));
    }

    #[test]
    fn what_is_open_to_everybody_or_to_the_owner_is_not_closed() {
        let c = c();
        assert!(!closed("D:NO_ACCESS_CONTROL", ME, &c));
        assert!(closed(&close("D:NO_ACCESS_CONTROL", ME, &c, false, false).unwrap(), ME, &c));
        // Its owner may write a new list.
        assert!(!closed("D:P", ME, &c));
        assert!(!closed("D:P(A;;FA;;;SY)", ME, &c));
        assert!(!closed(&format!("D:P(XA;OICIIO;FA;;;OW;{})", c.own), ME, &c));
        assert!(!closed(&format!("D:P(XA;;FA;;;OW;{})(XA;;FA;;;{ME};{})", c.own, c.others), ME, &c), "the person by the wider condition");
    }

    #[test]
    fn a_condition_of_somebody_elses_is_not_thrown_away() {
        let c = c();
        assert_eq!(close("D:(XA;;FA;;;WD;(@USER.Title==\"a) (b\"))", ME, &c, false, false), None);
        assert!(List::of("D:(A;;FA;;;WD").is_none());
        assert!(List::of("").is_none());
    }

    #[test]
    fn opening_gives_back_the_entries_as_they_were() {
        let c = c();
        let own = format!("D:P(A;OICI;FA;;;{ME})(D;;WP;;;WD)");
        let now = close(&own, ME, &c, true, false).unwrap();
        assert!(ours(&now, ME, &c));
        assert_eq!(open(&now, ME, &c), Some((own, true)));
        let inherited = format!("D:AI(XA;ID;FA;;;{ME};{})", c.own);
        assert!(!ours(&inherited, ME, &c));
    }

    #[test]
    fn a_blocked_folder_in_a_closed_one_is_closed_by_itself_and_goes_back_to_what_comes_from_above() {
        let c = c();
        let own = "(A;OICI;FR;;;BU)";
        let inner = format!("D:AI(XA;OICI;FR;;;BU;{})(XA;OICIID;FA;;;{ME};{})(XA;OICIID;FA;;;OW;{})", c.others, c.own, c.own);
        assert!(closed(&inner, ME, &c) && !cut_off(&inner));
        let was = open(&inner, ME, &c).unwrap();
        assert_eq!(was, (format!("D:{own}"), false));
        let now = close(&inner, ME, &c, true, true).unwrap();
        assert!(cut_off(&now) && closed(&now, ME, &c), "opening the outer one takes nothing from it");
        assert!(now.contains(&format!("(XA;OICI;FA;;;{ME};{})", c.own)));
        assert_eq!(open(&was.0, ME, &c), Some(was.clone()));
    }

    /// As Windows 11 spelled them for a folder in a person's home, with the person's own number exchanged.
    #[test]
    fn the_lists_are_read_as_the_system_spells_them() {
        const ANY: &str = "(Member_of_any {SID(S-1-2-0), SID(NU), SID(S-1-5-3), SID(SU)})";
        let others = format!("({ANY} || (Not_Member_of {{SID({ME})}}))");
        let c = Conditions::of(&format!("D:P(XA;;FA;;;{ME};{ANY})(XA;;FA;;;{ME};{others})")).unwrap();
        assert_eq!((c.own.as_str(), c.others.as_str()), (ANY, others.as_str()));
        let before = format!("D:(A;OICIID;FA;;;SY)(A;OICIID;FA;;;BA)(A;OICIID;FA;;;{ME})");
        let given = close(&before, ME, &c, true, true).unwrap();
        let after = format!("D:PAI(A;OICI;FA;;;SY)(XA;OICI;FA;;;BA;{others})(XA;OICI;FA;;;{ME};{ANY})(XA;OICI;FA;;;OW;{ANY})");
        assert_eq!(given, after.replace("PAI", "P"));
        assert!(closed(&after, ME, &c));
        assert_eq!(open(&before, ME, &c), Some(("D:".into(), false)), "all it had came from above");
        let inherited = format!("(A;ID;FA;;;SY)(XA;ID;FA;;;BA;{others})(XA;ID;FA;;;{ME};{ANY})(XA;ID;FA;;;OW;{ANY})");
        assert!(closed(&format!("D:AI{inherited}"), ME, &c));
        // One that was moved in is told with the permissions it came with, as its own.
        let moved = format!("D:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;FA;;;{ME})");
        assert!(!closed(&moved, ME, &c));
        let now = close(&moved, ME, &c, false, false).unwrap();
        assert!(closed(&now, ME, &c));
        assert_eq!(open(&now, ME, &c), Some((moved, true)));
        assert!(closed(&format!("D:AI(XA;;FA;;;OW;{ANY}){inherited}"), ME, &c));
    }
}
