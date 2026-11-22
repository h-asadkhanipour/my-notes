//! snotes: command-line front end for notes-core. It holds no rules of its own.

use std::env;
use std::io::{self, IsTerminal, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, ExitCode, Stdio};

use notes_core::crypto::KdfParams;
use notes_core::record::{id_to_hex, Id, Record};
use notes_core::vault::Vault;
use notes_core::Error as CoreError;
use zeroize::Zeroizing;

const USAGE: &str = "\
snotes - encrypted notes

usage: snotes [--dir DIR] --device NAME <command> [arguments]

Every device needs its own NAME (for example desktop, phone). Two devices that
share a name would write the same file. NAME can also come from $SNOTES_DEVICE.
DIR defaults to $XDG_DATA_HOME/snotes or ~/.local/share/snotes.

commands:
  init                                  create a new vault
  add <category> <title> [--body TEXT]  add a note (body from stdin if --body is absent)
  list [category]                       list notes
  show <id>                             show a note (all versions if in conflict)
  edit <id> [--category C] [--title T] [--body TEXT|-]
  rm <id>                               delete a note
  search <text>                         search category, title and body
  resolve <id> <version-id>             settle a conflict with the chosen version
  export <file>                         write all current notes into one portable file
  import <file>                         add the notes of an exported file
  help                                  this text

ids are the first characters printed by 'list' (at least 4).
Pre-release software: use fake data only.
";

struct Args {
    dir: Option<PathBuf>,
    device: Option<String>,
    rest: Vec<String>,
}

fn es(e: CoreError) -> String {
    e.to_string()
}

fn parse_args(raw: Vec<String>) -> Result<Args, String> {
    let mut dir = None;
    let mut device = None;
    let mut rest = Vec::new();
    let mut it = raw.into_iter();
    while let Some(a) = it.next() {
        match a.as_str() {
            "--dir" => dir = Some(PathBuf::from(it.next().ok_or("--dir needs a value")?)),
            "--device" => device = Some(it.next().ok_or("--device needs a value")?),
            _ => rest.push(a),
        }
    }
    Ok(Args { dir, device, rest })
}

fn take_flag(args: &mut Vec<String>, name: &str) -> Result<Option<String>, String> {
    let Some(i) = args.iter().position(|a| a == name) else {
        return Ok(None);
    };
    if i + 1 >= args.len() {
        return Err(format!("{name} needs a value"));
    }
    let value = args.remove(i + 1);
    args.remove(i);
    Ok(Some(value))
}

fn default_dir() -> PathBuf {
    if let Some(x) = env::var_os("XDG_DATA_HOME") {
        return PathBuf::from(x).join("snotes");
    }
    if let Some(h) = env::var_os("HOME") {
        return PathBuf::from(h).join(".local/share/snotes");
    }
    PathBuf::from("snotes-vault")
}

fn short(id: &Id) -> String {
    id_to_hex(id)[..8].to_owned()
}

fn set_echo(on: bool) {
    let _ = Command::new("stty")
        .arg(if on { "echo" } else { "-echo" })
        .stdin(Stdio::inherit())
        .status();
}

fn read_passphrase(prompt: &str) -> Result<Zeroizing<String>, String> {
    let interactive = io::stdin().is_terminal();
    if interactive {
        eprint!("{prompt}");
        let _ = io::stderr().flush();
        set_echo(false);
    }
    let mut line = Zeroizing::new(String::new());
    let read = io::stdin().read_line(&mut line);
    if interactive {
        set_echo(true);
        eprintln!();
    }
    read.map_err(|e| e.to_string())?;
    while line.ends_with('\n') || line.ends_with('\r') {
        line.pop();
    }
    if line.is_empty() {
        return Err("passphrase must not be empty".to_owned());
    }
    Ok(line)
}

fn read_body() -> Result<Zeroizing<String>, String> {
    if io::stdin().is_terminal() {
        eprintln!("Enter the note body, then press Ctrl-D:");
    }
    let mut body = Zeroizing::new(String::new());
    io::stdin()
        .read_to_string(&mut body)
        .map_err(|e| e.to_string())?;
    Ok(body)
}

fn open_vault(dir: &Path, device: &str) -> Result<Vault, String> {
    let pass = read_passphrase("Passphrase: ")?;
    let vault = Vault::open(dir, device, pass.as_bytes()).map_err(|e| match e {
        CoreError::NotFound(_) => format!("{e} (run 'snotes init' first)"),
        other => other.to_string(),
    })?;
    for p in vault.problems() {
        eprintln!("warning: {}: {}", p.file, p.problem);
    }
    Ok(vault)
}

fn print_version(r: &Record) {
    println!("Category: {}\nTitle: {}\n\n{}", r.category, r.title, r.body);
}

fn cmd_init(dir: &Path, device: &str) -> Result<(), String> {
    let first = read_passphrase("New passphrase: ")?;
    let second = read_passphrase("Repeat passphrase: ")?;
    if *first != *second {
        return Err("the two passphrases do not match".to_owned());
    }
    Vault::create(dir, device, first.as_bytes(), KdfParams::DEFAULT).map_err(es)?;
    println!("Vault created in {}", dir.display());
    eprintln!("Reminder: pre-release software. Use fake data only until the security review is done.");
    Ok(())
}

fn cmd_add(dir: &Path, device: &str, mut args: Vec<String>) -> Result<(), String> {
    let body_flag = take_flag(&mut args, "--body")?;
    if args.len() != 2 {
        return Err("usage: add <category> <title> [--body TEXT]".to_owned());
    }
    let mut vault = open_vault(dir, device)?;
    let body = match body_flag {
        Some(b) => Zeroizing::new(b),
        None => read_body()?,
    };
    let id = vault.add(&args[0], &args[1], &body).map_err(es)?;
    println!("{}", short(&id));
    Ok(())
}

fn cmd_list(dir: &Path, device: &str, args: &[String]) -> Result<(), String> {
    if args.len() > 1 {
        return Err("usage: list [category]".to_owned());
    }
    let filter = args.first().map(|s| s.to_lowercase());
    let vault = open_vault(dir, device)?;
    let mut rows: Vec<(String, String, String, String)> = Vec::new();
    for note in vault.notes() {
        if note.is_deleted() {
            continue;
        }
        let Some(head) = note.heads.first() else {
            continue;
        };
        if filter
            .as_ref()
            .is_some_and(|f| head.category.to_lowercase() != *f)
        {
            continue;
        }
        let flag = if note.is_conflict() {
            format!(" [CONFLICT x{}]", note.heads.len())
        } else {
            String::new()
        };
        rows.push((
            head.category.clone(),
            head.title.clone(),
            short(&note.note_id),
            flag,
        ));
    }
    rows.sort();
    for (category, title, id, flag) in rows {
        println!("{id}  {category}  {title}{flag}");
    }
    Ok(())
}

fn cmd_show(dir: &Path, device: &str, args: &[String]) -> Result<(), String> {
    if args.len() != 1 {
        return Err("usage: show <id>".to_owned());
    }
    let vault = open_vault(dir, device)?;
    let id = vault.find_note(&args[0]).map_err(es)?;
    let note = vault.note(&id).map_err(es)?;
    match note.heads.as_slice() {
        [head] if head.deleted => Err("note is deleted".to_owned()),
        [head] => {
            print_version(head);
            Ok(())
        }
        heads => {
            println!(
                "CONFLICT: {} versions. Settle it with: resolve {} <version-id>",
                heads.len(),
                short(&id)
            );
            for h in heads {
                println!("\n=== version {} (edit #{}) ===", short(&h.rec_id), h.counter);
                if h.deleted {
                    println!("(deleted)");
                } else {
                    print_version(h);
                }
            }
            Ok(())
        }
    }
}

fn cmd_edit(dir: &Path, device: &str, mut args: Vec<String>) -> Result<(), String> {
    let category = take_flag(&mut args, "--category")?;
    let title = take_flag(&mut args, "--title")?;
    let body = take_flag(&mut args, "--body")?;
    if args.len() != 1 || (category.is_none() && title.is_none() && body.is_none()) {
        return Err("usage: edit <id> [--category C] [--title T] [--body TEXT|-]".to_owned());
    }
    let mut vault = open_vault(dir, device)?;
    let body = match body {
        Some(b) if b == "-" => Some(read_body()?),
        Some(b) => Some(Zeroizing::new(b)),
        None => None,
    };
    let id = vault.find_note(&args[0]).map_err(es)?;
    vault
        .edit(
            &id,
            category.as_deref(),
            title.as_deref(),
            body.as_ref().map(|b| b.as_str()),
        )
        .map_err(es)
}

fn cmd_rm(dir: &Path, device: &str, args: &[String]) -> Result<(), String> {
    if args.len() != 1 {
        return Err("usage: rm <id>".to_owned());
    }
    let mut vault = open_vault(dir, device)?;
    let id = vault.find_note(&args[0]).map_err(es)?;
    vault.delete(&id).map_err(es)
}

fn cmd_search(dir: &Path, device: &str, args: &[String]) -> Result<(), String> {
    if args.len() != 1 {
        return Err("usage: search <text>".to_owned());
    }
    let needle = args[0].to_lowercase();
    let vault = open_vault(dir, device)?;
    let mut rows: Vec<(String, String, String)> = Vec::new();
    for note in vault.notes() {
        let hit = note.heads.iter().any(|h| {
            !h.deleted
                && (h.category.to_lowercase().contains(&needle)
                    || h.title.to_lowercase().contains(&needle)
                    || h.body.to_lowercase().contains(&needle))
        });
        if !hit {
            continue;
        }
        if let Some(head) = note.heads.first() {
            rows.push((head.category.clone(), head.title.clone(), short(&note.note_id)));
        }
    }
    rows.sort();
    for (category, title, id) in rows {
        println!("{id}  {category}  {title}");
    }
    Ok(())
}

fn cmd_resolve(dir: &Path, device: &str, args: &[String]) -> Result<(), String> {
    if args.len() != 2 {
        return Err("usage: resolve <id> <version-id>".to_owned());
    }
    let mut vault = open_vault(dir, device)?;
    let id = vault.find_note(&args[0]).map_err(es)?;
    let version = vault.find_version(&id, &args[1]).map_err(es)?;
    vault.resolve(&id, &version).map_err(es)
}

fn cmd_export(dir: &Path, device: &str, args: &[String]) -> Result<(), String> {
    if args.len() != 1 {
        return Err("usage: export <file>".to_owned());
    }
    let vault = open_vault(dir, device)?;
    let count = vault.export(Path::new(&args[0])).map_err(es)?;
    println!("wrote {count} records to {}", args[0]);
    Ok(())
}

fn cmd_import(dir: &Path, device: &str, args: &[String]) -> Result<(), String> {
    if args.len() != 1 {
        return Err("usage: import <file>".to_owned());
    }
    let mut vault = open_vault(dir, device)?;
    let added = vault.import(Path::new(&args[0])).map_err(es)?;
    println!("added {added} records");
    Ok(())
}

fn run() -> Result<(), String> {
    let raw: Vec<String> = env::args().skip(1).collect();
    let args = parse_args(raw)?;
    let mut rest = args.rest;
    if rest.is_empty() || matches!(rest[0].as_str(), "help" | "--help" | "-h") {
        print!("{USAGE}");
        return Ok(());
    }
    let command = rest.remove(0);
    let dir = args.dir.unwrap_or_else(default_dir);
    let device = args
        .device
        .or_else(|| env::var("SNOTES_DEVICE").ok())
        .ok_or("--device NAME is required (use a different name on every device, e.g. desktop or phone)")?;

    match command.as_str() {
        "init" => cmd_init(&dir, &device),
        "add" => cmd_add(&dir, &device, rest),
        "list" => cmd_list(&dir, &device, &rest),
        "show" => cmd_show(&dir, &device, &rest),
        "edit" => cmd_edit(&dir, &device, rest),
        "rm" => cmd_rm(&dir, &device, &rest),
        "search" => cmd_search(&dir, &device, &rest),
        "resolve" => cmd_resolve(&dir, &device, &rest),
        "export" => cmd_export(&dir, &device, &rest),
        "import" => cmd_import(&dir, &device, &rest),
        other => Err(format!("unknown command '{other}' (try 'snotes help')")),
    }

}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(message) => {
            eprintln!("error: {message}");
            ExitCode::FAILURE
        }
    }
}
