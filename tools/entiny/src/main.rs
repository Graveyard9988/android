mod build_apk;
mod changed;
mod checker;
mod collate;
mod config;
mod conflicts;
mod export;
mod generate_tl;
mod gradle;
mod grants;
mod icon_packs;
mod icons;
mod import;
mod launcher;
mod leaks;
mod links;
mod lint;
mod native_deps;
mod patch_stack;
mod post;
mod prepare_host;
mod preview;
mod rebase;
mod register;
mod release;
mod repo;
mod send;
mod setup;
mod sort_strings;
mod splash;
mod theme;
mod tl_parser;
mod tlgen_lists;
mod translations;
mod verify_reorg;

use std::process::ExitCode;

pub type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

const USAGE: &str = "usage: entiny <command>
  checker [--res-only] [--variant=plugins|pluginless]
  check-translations [iso ...]
  sort-strings [--check]
  export [--check] [--tip=<revision>] [repository]
  patch <area>/<name>.patch [revision]
  verify-reorg <before> [after] [--stack=<repository>]
  changed-patches [revision]
  lint-patches [--check]
  rebase <commit|latest>
  setup [--force] [--ci] [--no-submodules] [--variant=plugins|pluginless] [--pluginless]
  gradle <arguments>
  prepare-host [--provider] [--apply] [--fetch] [--plan-json]
  build-apk [--version-code <YYYYMMDDN0>] [--host-build <40-hex>] [--abi <abi>] [--beta] [--committed] [--no-check]
  generate-tl [int53-candidates.json]
  generate-grants
  generate-icons
  generate-icon-packs
  preview-icons
  push-theme [light|dark|amoled ...] [-s <serial>] [--watch] [--clear]
  generate-splash-art
  rebase-conflicts
  forced-indexes
  leaks-report <dump> [--mat <path>] [--xmx 8g] [--out <dir>] [--no-run-mat]
  heap-probe <dump> <command> [args...]
  release-version
  release-commits <base> <head>
  release-notes [out dir]
  release-github [out dir | --changelog <file>]
  release-site [out dir]
  release-send [out dir] [--ci-only] [--dry-run]
  changelog-release";

fn run() -> Result<ExitCode> {
    let args = std::env::args().skip(1).collect::<Vec<_>>();
    let Some((command, rest)) = args.split_first() else {
        return Err(USAGE.into());
    };
    let root = repo::root()?;
    if command == "gradle" {
        return gradle::run(&root, rest);
    }
    let passed = match command.as_str() {
        "checker" => checker::run(&root, rest),
        "check-translations" => translations::run(&root, rest),
        "sort-strings" => sort_strings::run(&root, rest.iter().any(|a| a == "--check")),
        "export" => export::run(&root, rest),
        "verify-reorg" => verify_reorg::run(&root, rest),
        "patch" => register::run(&root, rest),
        "changed-patches" => changed::run(&root, rest),
        "lint-patches" => lint::run(&root, rest),
        "rebase" => rebase::run(&root, rest),
        "setup" => setup::run(&root, rest),
        "build-apk" => build_apk::run(&root, rest),
        "prepare-host" => prepare_host::run(&root, rest),
        "generate-tl" => {
            generate_tl::generate(&root, rest.first().map(std::path::Path::new)).map(|_| {
                repo::success("TL typings and tables generated");
                true
            })
        }
        "generate-grants" => grants::generate(&root).map(|_| true),
        "generate-icons" => launcher::generate(&root),
        "generate-icon-packs" => icon_packs::generate(&root),
        "preview-icons" => preview::generate(&root),
        "push-theme" => theme::push(&root, rest),
        "generate-splash-art" => splash::generate(&root),
        "rebase-conflicts" => conflicts::stopped(&root),
        "forced-indexes" => conflicts::forced_indexes(&root),
        "leaks-report" => leaks::report(rest),
        "heap-probe" => leaks::probe(&root, rest),
        "release-version" => release::version(&root),
        "release-commits" => release::commits(rest),
        "release-notes" => release::notes(&root, rest),
        "release-github" => release::github(rest),
        "release-site" => release::site(rest),
        "release-send" => send::run(rest),
        "changelog-release" => release::changelog(&root),
        _ => Err(USAGE.into()),
    }?;
    Ok(if passed {
        ExitCode::SUCCESS
    } else {
        ExitCode::FAILURE
    })
}

fn main() -> ExitCode {
    run().unwrap_or_else(|error| {
        eprintln!("entiny: {error}");
        ExitCode::FAILURE
    })
}
