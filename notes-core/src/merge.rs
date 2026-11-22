//! Merging the records of all device files into notes. See FORMAT.md, "Merge rules".

use std::collections::{BTreeMap, BTreeSet};

use crate::record::{Id, Record};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Note {
    pub note_id: Id,
    /// Versions that no other version replaces. One head: resolved. More: conflict.
    pub heads: Vec<Record>,
}

impl Note {
    pub fn is_conflict(&self) -> bool {
        self.heads.len() > 1
    }

    pub fn is_deleted(&self) -> bool {
        matches!(self.heads.as_slice(), [only] if only.deleted)
    }

    /// The current version, or `None` when the note is in conflict.
    pub fn current(&self) -> Option<&Record> {
        match self.heads.as_slice() {
            [only] => Some(only),
            _ => None,
        }
    }

}

/// Merges records into notes. The result does not depend on the order of `records`,
/// and repeated records change nothing.
pub fn merge(records: &[Record]) -> Vec<Note> {
    let mut by_id: BTreeMap<Id, &Record> = BTreeMap::new();
    for r in records {
        by_id.entry(r.rec_id).or_insert(r);
    }

    let mut groups: BTreeMap<Id, Vec<&Record>> = BTreeMap::new();
    for r in by_id.into_values() {
        groups.entry(r.note_id).or_default().push(r);
    }

    groups
        .into_iter()
        .map(|(note_id, group)| {
            let counters: BTreeMap<Id, u64> =
                group.iter().map(|r| (r.rec_id, r.counter)).collect();
            let mut referenced: BTreeSet<Id> = BTreeSet::new();
            for r in &group {
                for p in &r.parents {
                    if counters.get(p).is_some_and(|&pc| pc < r.counter) {
                        referenced.insert(*p);
                    }
                }
            }
            let mut heads: Vec<Record> = group
                .iter()
                .filter(|r| !referenced.contains(&r.rec_id))
                .map(|r| (*r).clone())
                .collect();
            heads.sort_by(|a, b| a.counter.cmp(&b.counter).then(a.rec_id.cmp(&b.rec_id)));
            Note { note_id, heads }
        })
        .collect()

}

#[cfg(test)]
mod tests {
    use super::*;

    fn rec(id: u8, note: u8, parents: &[u8], counter: u64, deleted: bool, body: &str) -> Record {
        Record {
            rec_id: [id; 16],
            note_id: [note; 16],
            parents: parents.iter().map(|p| [*p; 16]).collect(),
            counter,
            deleted,
            category: "c".into(),
            title: "t".into(),
            body: body.into(),
        }
    }

    #[test]
    fn a_chain_has_one_head() {
        let notes = merge(&[rec(1, 9, &[], 1, false, "a"), rec(2, 9, &[1], 2, false, "b")]);
        assert_eq!(notes.len(), 1);
        assert_eq!(notes[0].current().unwrap().body, "b");
    }

    #[test]
    fn disjoint_notes_do_not_interfere() {
        let notes = merge(&[
            rec(1, 8, &[], 1, false, "a"),
            rec(2, 9, &[], 1, false, "b"),
            rec(3, 9, &[2], 2, false, "c"),
        ]);
        assert_eq!(notes.len(), 2);
        assert!(notes.iter().all(|n| !n.is_conflict()));
    }

    #[test]
    fn two_edits_of_the_same_version_conflict_until_resolved() {
        let base = rec(1, 9, &[], 1, false, "base");
        let left = rec(2, 9, &[1], 2, false, "left");
        let right = rec(3, 9, &[1], 2, false, "right");
        let notes = merge(&[base.clone(), left.clone(), right.clone()]);
        assert!(notes[0].is_conflict());
        assert_eq!(notes[0].heads.len(), 2);

        let resolved = rec(4, 9, &[2, 3], 3, false, "left");
        let notes = merge(&[base, left, right, resolved]);
        assert!(!notes[0].is_conflict());
        assert_eq!(notes[0].current().unwrap().rec_id, [4; 16]);
    }

    #[test]
    fn delete_versus_edit_conflicts() {
        let notes = merge(&[
            rec(1, 9, &[], 1, false, "base"),
            rec(2, 9, &[1], 2, true, ""),
            rec(3, 9, &[1], 2, false, "edited"),
        ]);
        assert!(notes[0].is_conflict());
        assert!(notes[0].heads.iter().any(|h| h.deleted));
    }

    #[test]
    fn a_delete_syncs_like_any_edit() {
        let notes = merge(&[rec(1, 9, &[], 1, false, "base"), rec(2, 9, &[1], 2, true, "")]);
        assert!(notes[0].is_deleted());
    }

    #[test]
    fn merge_does_not_depend_on_order_and_ignores_repeats() {
        let a = rec(1, 9, &[], 1, false, "base");
        let b = rec(2, 9, &[1], 2, false, "left");
        let c = rec(3, 9, &[1], 2, false, "right");
        let d = rec(4, 8, &[], 1, false, "other note");
        let one = merge(&[a.clone(), b.clone(), c.clone(), d.clone()]);
        let two = merge(&[d.clone(), c.clone(), b.clone(), a.clone()]);
        let three = merge(&[a.clone(), b.clone(), a, c, d, b]);
        assert_eq!(one, two);
        assert_eq!(one, three);
    }

    #[test]
    fn a_missing_parent_is_not_an_error() {
        let notes = merge(&[rec(2, 9, &[1], 2, false, "child of a version not synced yet")]);
        assert_eq!(notes.len(), 1);
        assert!(!notes[0].is_conflict());
    }

    #[test]
    fn cyclic_links_are_ignored() {
        let notes = merge(&[rec(1, 9, &[2], 1, false, "a"), rec(2, 9, &[1], 1, false, "b")]);
        assert_eq!(notes.len(), 1);
        assert_eq!(notes[0].heads.len(), 2);
    }

}
