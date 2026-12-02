use plugin_analyzer::{analyze, Decision};

#[test]
fn constant_return_functions_do_not_reduce_coverage() {
    for (name, source) in [
        ("sample.inu.js", "const enabled = () => true;"),
        ("sample.inu.js", "function count() { return 3; }"),
        ("sample.plugin", "def count():\n    return 3\n"),
    ] {
        let report = analyze(name, source.as_bytes());
        assert_eq!(report.decision, Decision::NoFindings, "{:?}", report.limits);
    }
}

#[test]
fn calls_and_default_expressions_still_reduce_coverage() {
    for source in [
        "const count = () => extension.getCount();",
        "function count(n = extension.getCount()) { return 3; }",
    ] {
        let report = analyze("sample.inu.js", source.as_bytes());
        assert!(report
            .limits
            .iter()
            .any(|limit| limit == "interprocedural_flow_not_resolved"));
    }
}
