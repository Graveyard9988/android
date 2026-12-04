use crate::{
    Result,
    repo::{names, native, success},
};
use image::{ImageFormat, RgbaImage, imageops};
use std::path::Path;

const CANVAS: u32 = 432;
const DIAMETER: u32 = 288;
const SAMPLES: u32 = 8;
const CONCEPTS: &str = "src/res/launcher/concepts/webp";

fn coverage(x: u32, y: u32) -> f64 {
    let radius = f64::from(DIAMETER) / 2.0;
    let inside = (0..SAMPLES * SAMPLES)
        .filter(|sample| {
            let offset = |step: u32| (f64::from(step) + 0.5) / f64::from(SAMPLES);
            let dx = f64::from(x) + offset(sample % SAMPLES) - radius;
            let dy = f64::from(y) + offset(sample / SAMPLES) - radius;
            dx * dx + dy * dy <= radius * radius
        })
        .count();
    inside as f64 / f64::from(SAMPLES * SAMPLES)
}

fn circle(art: &RgbaImage) -> RgbaImage {
    let offset = (CANVAS - DIAMETER) / 2;
    let mut crop = imageops::crop_imm(art, offset, offset, DIAMETER, DIAMETER).to_image();
    for (x, y, pixel) in crop.enumerate_pixels_mut() {
        pixel[3] = (coverage(x, y) * 255.0).round() as u8;
    }
    crop
}

/// Circle crops of the concept launcher art for the android 12 splash screen.
pub fn generate(root: &Path) -> Result<bool> {
    let directory = native(root, CONCEPTS);
    let mut sources = names(&directory)?
        .into_iter()
        .filter_map(|(name, _)| {
            let concept = name
                .strip_prefix("icon_bg_concept_")?
                .strip_suffix(".webp")?;
            Some(concept.to_owned())
        })
        .collect::<Vec<_>>();
    sources.sort();
    for concept in &sources {
        let source = directory.join(format!("icon_bg_concept_{concept}.webp"));
        let art = image::open(&source)?.to_rgba8();
        if art.dimensions() != (CANVAS, CANVAS) {
            let (width, height) = art.dimensions();
            return Err(format!(
                "{}: expected {CANVAS}x{CANVAS}, got {width}x{height}",
                source.display()
            )
            .into());
        }
        let name = format!("inu_splash_art_{concept}.webp");
        circle(&art).save_with_format(directory.join(&name), ImageFormat::WebP)?;
        println!("{name}");
    }
    success(&format!("generated {} splash images", sources.len()));
    Ok(true)
}
