use crate::{Result, repo::step};
use filetime::FileTime;
use regex::Regex;
use std::{
    fs,
    io::ErrorKind,
    path::{Path, PathBuf},
    process::{Command, ExitStatus},
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
        mpsc,
    },
    thread,
    time::{Duration, SystemTime},
};

// entiny: same directory lock as proper-lockfile, so the typescript and rust runners exclude each other
const STALE: Duration = Duration::from_secs(10);
const REFRESH: Duration = Duration::from_secs(5);

struct Lock {
    stop: Option<mpsc::Sender<()>>,
    refresher: Option<thread::JoinHandle<()>>,
    path: PathBuf,
}

fn is_stale(path: &Path) -> bool {
    fs::metadata(path)
        .and_then(|m| m.modified())
        .is_ok_and(|time| {
            SystemTime::now()
                .duration_since(time)
                .is_ok_and(|age| age > STALE)
        })
}

impl Lock {
    fn acquire(path: PathBuf) -> Result<Self> {
        let mut pause = Duration::from_millis(200);
        let mut announced = false;
        loop {
            match fs::create_dir(&path) {
                Ok(()) => break,
                Err(error) if error.kind() == ErrorKind::AlreadyExists => {}
                Err(error) => return Err(format!("{}: {error}", path.display()).into()),
            }
            if is_stale(&path) {
                let _ = fs::remove_dir(&path);
                continue;
            }
            if !announced {
                step("Waiting for another build to finish");
                announced = true;
            }
            thread::sleep(pause);
            pause = (pause * 2).min(Duration::from_secs(1));
        }
        let (stop, stopped) = mpsc::channel::<()>();
        let held = path.clone();
        let refresher = thread::spawn(move || {
            while stopped.recv_timeout(REFRESH) == Err(mpsc::RecvTimeoutError::Timeout) {
                if let Err(error) = filetime::set_file_mtime(&held, FileTime::now()) {
                    eprintln!("build lock compromised: {error}");
                }
            }
        });
        Ok(Self {
            stop: Some(stop),
            refresher: Some(refresher),
            path,
        })
    }
}

impl Drop for Lock {
    fn drop(&mut self) {
        drop(self.stop.take());
        if let Some(handle) = self.refresher.take() {
            let _ = handle.join();
        }
        let _ = fs::remove_dir(&self.path);
    }
}

// entiny: upstream ships no gradlew.bat, so this does what gradlew does with the studio jdk
fn wrapper(cwd: &Path, args: &[String]) -> Result<Command> {
    if !cfg!(windows) {
        let mut command = Command::new("./gradlew");
        command.args(args);
        return Ok(command);
    }
    let studio = fs::read_to_string(cwd.join(".gradle/config.properties"))
        .ok()
        .and_then(|text| {
            let home = Regex::new(r"(?m)^[\t ]*java\.home[\t ]*[=:]([^\r\n]*)").ok()?;
            let raw = home.captures(&text)?[1].trim().to_owned();
            let escape = Regex::new(r"\\([\\:= ])").ok()?;
            Some(escape.replace_all(&raw, "$1").into_owned())
        });
    let home = std::env::var("JAVA_HOME")
        .ok()
        .filter(|v| !v.is_empty())
        .or(studio)
        .filter(|v| !v.is_empty());
    let java = home.map_or_else(
        || PathBuf::from("java.exe"),
        |home| Path::new(&home).join("bin/java.exe"),
    );
    let mut command = Command::new(java);
    command
        .arg("-Dorg.gradle.appname=gradlew")
        .arg("-classpath")
        .arg(cwd.join("gradle/wrapper/gradle-wrapper.jar"))
        .arg("org.gradle.wrapper.GradleWrapperMain")
        .args(args);
    Ok(command)
}

fn wait(mut command: Command) -> std::io::Result<ExitStatus> {
    // entiny: ctrl+c reaches gradle through the process group, the lock must outlive it
    let interrupted = Arc::new(AtomicBool::new(false));
    signal_hook::flag::register(signal_hook::consts::SIGINT, interrupted)?;
    let terminated = Arc::new(AtomicBool::new(false));
    signal_hook::flag::register(signal_hook::consts::SIGTERM, terminated.clone())?;
    let mut child = command.spawn()?;
    loop {
        if let Some(status) = child.try_wait()? {
            return Ok(status);
        }
        if cfg!(unix) && terminated.swap(false, Ordering::Relaxed) {
            Command::new("kill").arg(child.id().to_string()).status()?;
        }
        thread::sleep(Duration::from_millis(200));
    }
}

pub fn run(root: &Path, args: &[String]) -> Result<std::process::ExitCode> {
    let cwd = root.join("worktree");
    if !cwd.join("inu-build.properties").exists() {
        return Err("Run cargo entiny setup to prepare worktree first".into());
    }
    fs::create_dir_all(cwd.join(".gradle"))?;
    let lock = Lock::acquire(cwd.join(".gradle/inu-gradle.lock"))?;
    let mut command = wrapper(&cwd, args)?;
    command.current_dir(&cwd);
    let code = match wait(command) {
        Ok(status) => status
            .code()
            .and_then(|c| u8::try_from(c).ok())
            .unwrap_or(1),
        Err(error) => {
            eprintln!("{error}");
            if cfg!(windows) {
                eprintln!(
                    "Set JAVA_HOME to your JDK, or configure the Gradle JDK in Android Studio"
                );
            }
            1
        }
    };
    drop(lock);
    Ok(code.into())
}
