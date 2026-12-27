use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::Arc;

use jni::JNIEnv;
use jni::objects::{JByteArray, JByteBuffer, JClass, JIntArray};
use jni::sys::jlong;
use jxl::api::{
    AlphaMode, Event, ExtraChannel, JxlBitDepth, JxlColorEncoding, JxlColorProfile,
    JxlColorType, JxlDataFormat, JxlDecoder, JxlDecoderOptions, JxlOutputBuffer,
    JxlParallelRunner, JxlParallelRunnerFun, JxlPixelFormat, JxlPrimaries, JxlSignature,
    JxlTransferFunction, JxlWhitePoint, ProfileLevel, check_signature,
};
use moxcms::{
    ColorProfile, DataColorSpace, Layout, RenderingIntent, TransformF32Executor, TransformOptions,
};
use rayon::iter::{IntoParallelIterator, ParallelIterator};

const MAX_DIMENSION: usize = 16_384;
const MAX_PIXELS: usize = MAX_DIMENSION * MAX_DIMENSION;
const MAX_SAMPLES_EXCLUSIVE: usize = MAX_PIXELS * 4 + 1;

/// Android ColorSpace.Named identifiers mirrored in JxlNative.kt.
#[repr(i32)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ColorSpaceId {
    Srgb = 0,
    DisplayP3 = 1,
    DciP3 = 2,
    Bt709 = 3,
    Bt2020 = 4,
    LinearSrgb = 5,
    Bt2020Pq = 6,
    Bt2020Hlg = 7,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ImageMeta {
    pub width: usize,
    pub height: usize,
    pub color_space: ColorSpaceId,
    pub is_f16: bool,
    pub is_animated: bool,
    pub num_loops: u32,
    pub has_alpha: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct FrameMeta {
    pub duration_ms: i32,
    pub has_more_frames: bool,
}

struct RayonParallelRunner;

impl JxlParallelRunner for RayonParallelRunner {
    fn run(&mut self, num: usize, fun: &JxlParallelRunnerFun<'_>) -> jxl::error::Result<()> {
        (0..num).into_par_iter().try_for_each(fun)
    }

    fn num_threads(&self) -> usize {
        rayon::current_num_threads()
    }
}

enum ColorPipeline {
    /// jxl-rs writes directly into the Android-compatible premultiplied RGBA8 or RGBA_F16 format.
    Direct,
    /// Decode to straight f32 samples, convert through moxcms to sRGB, premultiply alpha, pack u8.
    Cms {
        transform: Option<Arc<TransformF32Executor>>,
        input_kind: CmsInputKind,
        alpha_extra_index: Option<usize>,
    },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum CmsInputKind {
    Rgb,
    Rgba,
    Gray,
    GrayAlpha,
    Cmyk,
}

pub struct JxlSession {
    data: Vec<u8>,
    pos: usize,
    decoder: JxlDecoder,
    runner: RayonParallelRunner,
    meta: ImageMeta,
    pixel_format: JxlPixelFormat,
    pipeline: ColorPipeline,
    at_end: bool,
    // Reusable scratch storage across animation frames to avoid per-frame heap churn.
    scratch_aligned_f16: Vec<u16>,
    scratch_f32: Vec<f32>,
    scratch_alpha: Vec<f32>,
    scratch_cms_in: Vec<f32>,
    scratch_cms_out: Vec<f32>,
}

fn decoder_options(alpha_mode: AlphaMode) -> JxlDecoderOptions {
    let mut opts = JxlDecoderOptions::default();
    opts.adjust_orientation = true;
    opts.render_spot_colors = true;
    opts.coalescing = true;
    opts.skip_preview = true;
    opts.alpha_mode = alpha_mode;
    opts.max_profile_level = ProfileLevel::Main10;
    opts.sample_limit = Some(MAX_SAMPLES_EXCLUSIVE);
    opts
}

fn read_basic_info(
    data: &[u8],
    alpha_mode: AlphaMode,
) -> Result<(JxlDecoder, usize), String> {
    let mut decoder = JxlDecoder::new(decoder_options(alpha_mode));
    let mut slice = data;
    loop {
        match decoder
            .process(&mut slice, None, None)
            .map_err(|e| format!("Failed to parse JXL headers: {e}"))?
        {
            Event::BasicInfo => {
                let consumed = data.len() - slice.len();
                return Ok((decoder, consumed));
            }
            Event::NeedMoreInput { .. } => {
                return Err("Truncated JXL input while reading headers".into());
            }
            other => {
                return Err(format!("Unexpected JXL event while reading headers: {other:?}"));
            }
        }
    }
}

fn is_high_bit_depth(bit_depth: &JxlBitDepth) -> bool {
    match bit_depth {
        JxlBitDepth::Int { bits_per_sample } => *bits_per_sample > 8,
        JxlBitDepth::Float { .. } => true,
    }
}

fn match_native_color_space(profile: &JxlColorProfile, high_bit_depth: bool) -> Option<(ColorSpaceId, bool)> {
    let JxlColorProfile::Simple(encoding) = profile else {
        return None;
    };
    match encoding {
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::D65,
            primaries: JxlPrimaries::SRGB,
            transfer_function: JxlTransferFunction::SRGB,
            ..
        } => Some((ColorSpaceId::Srgb, high_bit_depth)),
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::D65,
            primaries: JxlPrimaries::P3,
            transfer_function: JxlTransferFunction::SRGB,
            ..
        } => Some((ColorSpaceId::DisplayP3, high_bit_depth)),
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::DCI,
            primaries: JxlPrimaries::P3,
            transfer_function: JxlTransferFunction::DCI,
            ..
        } => Some((ColorSpaceId::DciP3, high_bit_depth)),
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::D65,
            primaries: JxlPrimaries::SRGB,
            transfer_function: JxlTransferFunction::BT709,
            ..
        } => Some((ColorSpaceId::Bt709, high_bit_depth)),
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::D65,
            primaries: JxlPrimaries::BT2100,
            transfer_function: JxlTransferFunction::BT709,
            ..
        } => Some((ColorSpaceId::Bt2020, high_bit_depth)),
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::D65,
            primaries: JxlPrimaries::SRGB,
            transfer_function: JxlTransferFunction::Linear,
            ..
        } => Some((ColorSpaceId::LinearSrgb, true)),
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::D65,
            primaries: JxlPrimaries::BT2100,
            transfer_function: JxlTransferFunction::PQ,
            ..
        } => Some((ColorSpaceId::Bt2020Pq, true)),
        JxlColorEncoding::RgbColorSpace {
            white_point: JxlWhitePoint::D65,
            primaries: JxlPrimaries::BT2100,
            transfer_function: JxlTransferFunction::HLG,
            ..
        } => Some((ColorSpaceId::Bt2020Hlg, true)),
        JxlColorEncoding::GrayscaleColorSpace {
            white_point: JxlWhitePoint::D65,
            transfer_function: JxlTransferFunction::SRGB,
            ..
        } => Some((ColorSpaceId::Srgb, high_bit_depth)),
        JxlColorEncoding::GrayscaleColorSpace {
            white_point: JxlWhitePoint::D65,
            transfer_function: JxlTransferFunction::BT709,
            ..
        } => Some((ColorSpaceId::Bt709, high_bit_depth)),
        JxlColorEncoding::GrayscaleColorSpace {
            white_point: JxlWhitePoint::D65,
            transfer_function: JxlTransferFunction::Linear,
            ..
        } => Some((ColorSpaceId::LinearSrgb, true)),
        _ => None,
    }
}

fn build_cms_transform(
    profile: &JxlColorProfile,
    has_alpha: bool,
    has_black_channel: bool,
    num_extra_channels: usize,
    alpha_extra_index: Option<usize>,
) -> (JxlPixelFormat, ColorPipeline) {
    let parsed_profile = profile
        .try_as_icc()
        .and_then(|icc| ColorProfile::new_from_slice(&icc).ok());

    let Some(src_profile) = parsed_profile else {
        // Fallback if ICC cannot be synthesized/parsed: decode RGBA f32 directly and clamp to sRGB.
        let format = JxlPixelFormat::rgba_f32(num_extra_channels);
        return (
            format,
            ColorPipeline::Cms {
                transform: None,
                input_kind: CmsInputKind::Rgba,
                alpha_extra_index: None,
            },
        );
    };

    let dst_profile = ColorProfile::new_srgb();
    let opts = TransformOptions {
        rendering_intent: RenderingIntent::RelativeColorimetric,
        ..Default::default()
    };

    match (src_profile.color_space, has_black_channel) {
        (DataColorSpace::Cmyk, true) => {
            let transform = src_profile
                .create_transform_f32(Layout::Rgba, &dst_profile, Layout::Rgb, opts)
                .ok();
            let mut extra = vec![None; num_extra_channels];
            if let Some(idx) = alpha_extra_index {
                extra[idx] = Some(JxlDataFormat::f32());
            }
            let format = JxlPixelFormat {
                color_type: JxlColorType::Cmyk,
                color_data_format: Some(JxlDataFormat::f32()),
                extra_channel_format: extra,
            };
            (
                format,
                ColorPipeline::Cms {
                    transform,
                    input_kind: CmsInputKind::Cmyk,
                    alpha_extra_index,
                },
            )
        }
        (DataColorSpace::Gray, _) => {
            let transform = src_profile
                .create_transform_f32(Layout::Gray, &dst_profile, Layout::Rgb, opts)
                .ok();
            let (color_type, input_kind) = if has_alpha {
                (JxlColorType::GrayscaleAlpha, CmsInputKind::GrayAlpha)
            } else {
                (JxlColorType::Grayscale, CmsInputKind::Gray)
            };
            let format = JxlPixelFormat {
                color_type,
                color_data_format: Some(JxlDataFormat::f32()),
                extra_channel_format: vec![None; num_extra_channels],
            };
            (
                format,
                ColorPipeline::Cms {
                    transform,
                    input_kind,
                    alpha_extra_index: None,
                },
            )
        }
        _ => {
            let transform = src_profile
                .create_transform_f32(Layout::Rgb, &dst_profile, Layout::Rgb, opts)
                .ok();
            let (color_type, input_kind) = if has_alpha {
                (JxlColorType::Rgba, CmsInputKind::Rgba)
            } else {
                (JxlColorType::Rgb, CmsInputKind::Rgb)
            };
            let format = JxlPixelFormat {
                color_type,
                color_data_format: Some(JxlDataFormat::f32()),
                extra_channel_format: vec![None; num_extra_channels],
            };
            (
                format,
                ColorPipeline::Cms {
                    transform,
                    input_kind,
                    alpha_extra_index: None,
                },
            )
        }
    }
}

#[inline]
fn f32_to_u8(v: f32) -> u8 {
    (v.clamp(0.0, 1.0) * 255.0 + 0.5) as u8
}

impl JxlSession {
    pub fn open(data: Vec<u8>) -> Result<Self, String> {
        if !matches!(
            check_signature(&data),
            JxlSignature::Codestream | JxlSignature::Container
        ) {
            return Err("Not a valid JPEG XL file".into());
        }

        let (mut decoder, mut pos) = read_basic_info(&data, AlphaMode::Premultiplied)?;
        let info = decoder
            .basic_info()
            .ok_or_else(|| "Missing JXL basic info".to_string())?
            .clone();
        let embedded_profile = decoder
            .embedded_color_profile()
            .ok_or_else(|| "Missing JXL color profile".to_string())?
            .clone();

        let (width, height) = info.size;
        if width == 0 || height == 0 || width > MAX_DIMENSION || height > MAX_DIMENSION {
            return Err(format!("Unsupported JXL dimensions: {width}x{height}"));
        }
        let pixels = width
            .checked_mul(height)
            .ok_or_else(|| "JXL image dimensions overflow".to_string())?;
        if pixels > MAX_PIXELS {
            return Err(format!("JXL image too large: {width}x{height}"));
        }

        let alpha_extra_index = info
            .extra_channels
            .iter()
            .position(|c| c.ec_type == ExtraChannel::Alpha);
        let has_alpha = alpha_extra_index.is_some();
        let has_black_channel = info
            .extra_channels
            .iter()
            .any(|c| c.ec_type == ExtraChannel::Black);
        let num_extra_channels = info.extra_channels.len();
        let high_bd = is_high_bit_depth(&info.bit_depth);
        let is_animated = info.animation.is_some();
        let num_loops = info.animation.as_ref().map_or(0, |a| a.num_loops);

        // Decide output pixel format and color pipeline.
        // For XYB images whose embedded profile cannot be output directly (e.g., embedded ICC),
        // jxl-rs automatically outputs sRGB for integer formats or linear sRGB for float formats.
        let xyb_auto_fallback = !info.uses_original_profile && !embedded_profile.can_output_to();
        let (color_space, is_f16, pixel_format, pipeline) = if xyb_auto_fallback {
            if high_bd {
                (
                    ColorSpaceId::LinearSrgb,
                    true,
                    JxlPixelFormat::rgba_f16(num_extra_channels),
                    ColorPipeline::Direct,
                )
            } else {
                (
                    ColorSpaceId::Srgb,
                    false,
                    JxlPixelFormat::rgba8(num_extra_channels),
                    ColorPipeline::Direct,
                )
            }
        } else if let Some((cs, f16_out)) = match_native_color_space(&embedded_profile, high_bd) {
            let fmt = if f16_out {
                JxlPixelFormat::rgba_f16(num_extra_channels)
            } else {
                JxlPixelFormat::rgba8(num_extra_channels)
            };
            (cs, f16_out, fmt, ColorPipeline::Direct)
        } else {
            // Non-standard color profile (e.g., Gamma(2.2), custom primaries, embedded ICC, CMYK):
            // decode straight f32 and convert via moxcms in full precision before premultiplying.
            let (fmt, pipe) = build_cms_transform(
                &embedded_profile,
                has_alpha,
                has_black_channel,
                num_extra_channels,
                alpha_extra_index,
            );
            (ColorSpaceId::Srgb, false, fmt, pipe)
        };

        let bytes_per_pixel = if is_f16 { 8usize } else { 4usize };
        let frame_bytes = pixels
            .checked_mul(bytes_per_pixel)
            .ok_or_else(|| "JXL frame buffer size overflow".to_string())?;
        if frame_bytes > i32::MAX as usize {
            return Err("JXL frame exceeds maximum Android buffer size".into());
        }

        // If CMS runs on an image with alpha, re-open header with straight alpha so transfer
        // curves are applied before premultiplying RGB by alpha.
        if matches!(pipeline, ColorPipeline::Cms { .. }) && has_alpha {
            let (d, p) = read_basic_info(&data, AlphaMode::Unpremultiplied)?;
            decoder = d;
            pos = p;
        }

        decoder
            .set_pixel_format(pixel_format.clone())
            .map_err(|e| format!("Failed to configure JXL pixel format: {e}"))?;

        Ok(Self {
            data,
            pos,
            decoder,
            runner: RayonParallelRunner,
            meta: ImageMeta {
                width,
                height,
                color_space,
                is_f16,
                is_animated,
                num_loops,
                has_alpha,
            },
            pixel_format,
            pipeline,
            at_end: false,
            scratch_aligned_f16: Vec::new(),
            scratch_f32: Vec::new(),
            scratch_alpha: Vec::new(),
            scratch_cms_in: Vec::new(),
            scratch_cms_out: Vec::new(),
        })
    }

    pub fn meta(&self) -> ImageMeta {
        self.meta
    }

    pub fn expected_buffer_len(&self) -> usize {
        self.meta.width * self.meta.height * if self.meta.is_f16 { 8 } else { 4 }
    }

    fn reset_to_start(&mut self) -> Result<(), String> {
        self.decoder.reset();
        self.pos = 0;
        self.at_end = true;
        let mut slice = self.data.as_slice();
        loop {
            match self
                .decoder
                .process(&mut slice, None, None)
                .map_err(|e| format!("Failed to rewind JXL decoder: {e}"))?
            {
                Event::BasicInfo => {
                    self.pos = self.data.len() - slice.len();
                    self.decoder
                        .set_pixel_format(self.pixel_format.clone())
                        .map_err(|e| format!("Failed to restore JXL pixel format: {e}"))?;
                    self.at_end = false;
                    return Ok(());
                }
                Event::NeedMoreInput { .. } => {
                    return Err("Truncated JXL input during rewind".into());
                }
                other => {
                    return Err(format!("Unexpected JXL event during rewind: {other:?}"));
                }
            }
        }
    }

    pub fn decode_next_frame(&mut self, dst: &mut [u8]) -> Result<FrameMeta, String> {
        let expected = self.expected_buffer_len();
        if dst.len() < expected {
            return Err(format!(
                "Output buffer too small: got {}, expected {}",
                dst.len(),
                expected
            ));
        }
        let dst = &mut dst[..expected];

        let mut rewound = false;
        if self.at_end {
            self.reset_to_start()?;
            rewound = true;
        }
        // Mark session for reset on any early error return; cleared on successful decode with more frames.
        self.at_end = true;

        // Advance to next visible frame header.
        let mut slice = &self.data[self.pos..];
        loop {
            let start_len = slice.len();
            let ev = self
                .decoder
                .process(&mut slice, None, Some(&mut self.runner))
                .map_err(|e| format!("Failed to decode JXL frame header: {e}"))?;
            self.pos += start_len - slice.len();
            match ev {
                Event::FrameHeader => break,
                Event::Complete => {
                    // Reached end of codestream; rewind once and retry if looping.
                    if rewound {
                        return Err("JXL stream contains no decodable frames".into());
                    }
                    rewound = true;
                    self.reset_to_start()?;
                    self.at_end = true;
                    slice = &self.data[self.pos..];
                }
                Event::NeedMoreInput { .. } => {
                    return Err("Truncated JXL input before frame header".into());
                }
                Event::BasicInfo | Event::FrameComplete { .. } => {}
            }
        }

        let duration_ms = self
            .decoder
            .frame_header()
            .and_then(|h| h.duration)
            .unwrap_or(0.0)
            .round()
            .clamp(0.0, i32::MAX as f64) as i32;

        let width = self.meta.width;
        let height = self.meta.height;
        let pixels = width * height;

        let has_more_frames = match &self.pipeline {
            ColorPipeline::Direct => {
                if self.meta.is_f16 && !(dst.as_ptr() as usize).is_multiple_of(2) {
                    self.scratch_aligned_f16.resize(pixels * 4, 0);
                    let raw = unsafe {
                        std::slice::from_raw_parts_mut(
                            self.scratch_aligned_f16.as_mut_ptr() as *mut u8,
                            expected,
                        )
                    };
                    let more = self.decode_frame_into(raw, width * 8)?;
                    dst.copy_from_slice(raw);
                    more
                } else {
                    let row_bytes = width * if self.meta.is_f16 { 8 } else { 4 };
                    self.decode_frame_into(dst, row_bytes)?
                }
            }
            ColorPipeline::Cms {
                transform,
                input_kind,
                alpha_extra_index,
            } => {
                let transform = transform.clone();
                let input_kind = *input_kind;
                let has_alpha_extra = alpha_extra_index.is_some();
                let channels = match input_kind {
                    CmsInputKind::Gray => 1,
                    CmsInputKind::GrayAlpha => 2,
                    CmsInputKind::Rgb => 3,
                    CmsInputKind::Rgba | CmsInputKind::Cmyk => 4,
                };
                self.scratch_f32.resize(pixels * channels, 0.0);
                if has_alpha_extra {
                    self.scratch_alpha.resize(pixels, 1.0);
                }

                let more = self.decode_cms_f32_frame(channels, has_alpha_extra)?;
                self.apply_cms_and_pack(dst, transform.as_deref(), input_kind, has_alpha_extra)?;
                more
            }
        };

        self.at_end = !has_more_frames;

        Ok(FrameMeta {
            duration_ms,
            has_more_frames,
        })
    }

    fn decode_frame_into(&mut self, dst: &mut [u8], row_bytes: usize) -> Result<bool, String> {
        let height = self.meta.height;
        let mut slice = &self.data[self.pos..];
        let mut buffers = [JxlOutputBuffer::new(dst, height, row_bytes)];
        loop {
            let start_len = slice.len();
            let ev = self
                .decoder
                .process(&mut slice, Some(&mut buffers), Some(&mut self.runner))
                .map_err(|e| format!("Failed to decode JXL frame pixels: {e}"))?;
            self.pos += start_len - slice.len();
            match ev {
                Event::FrameComplete { has_more_frames } => return Ok(has_more_frames),
                Event::NeedMoreInput { .. } => {
                    // For truncated progressive files, flush any already-decoded progressive pass.
                    if self
                        .decoder
                        .flush_pixels(&mut buffers, Some(&mut self.runner))
                        .unwrap_or(false)
                    {
                        return Ok(false);
                    }
                    return Err("Truncated JXL frame data".into());
                }
                Event::Complete => return Ok(false),
                Event::BasicInfo | Event::FrameHeader => {}
            }
        }
    }

    fn decode_cms_f32_frame(
        &mut self,
        channels: usize,
        has_alpha_extra: bool,
    ) -> Result<bool, String> {
        let width = self.meta.width;
        let height = self.meta.height;
        let mut slice = &self.data[self.pos..];

        let color_bytes = unsafe {
            std::slice::from_raw_parts_mut(
                self.scratch_f32.as_mut_ptr() as *mut u8,
                self.scratch_f32.len() * size_of::<f32>(),
            )
        };
        let color_row_bytes = width * channels * size_of::<f32>();

        let mut buffers = Vec::with_capacity(2);
        buffers.push(JxlOutputBuffer::new(color_bytes, height, color_row_bytes));
        if has_alpha_extra {
            let alpha_bytes = unsafe {
                std::slice::from_raw_parts_mut(
                    self.scratch_alpha.as_mut_ptr() as *mut u8,
                    self.scratch_alpha.len() * size_of::<f32>(),
                )
            };
            buffers.push(JxlOutputBuffer::new(
                alpha_bytes,
                height,
                width * size_of::<f32>(),
            ));
        }

        loop {
            let start_len = slice.len();
            let ev = self
                .decoder
                .process(&mut slice, Some(&mut buffers), Some(&mut self.runner))
                .map_err(|e| format!("Failed to decode JXL frame pixels: {e}"))?;
            self.pos += start_len - slice.len();
            match ev {
                Event::FrameComplete { has_more_frames } => return Ok(has_more_frames),
                Event::NeedMoreInput { .. } => {
                    if self
                        .decoder
                        .flush_pixels(&mut buffers, Some(&mut self.runner))
                        .unwrap_or(false)
                    {
                        return Ok(false);
                    }
                    return Err("Truncated JXL frame data".into());
                }
                Event::Complete => return Ok(false),
                Event::BasicInfo | Event::FrameHeader => {}
            }
        }
    }

    fn apply_cms_and_pack(
        &mut self,
        dst: &mut [u8],
        transform: Option<&TransformF32Executor>,
        input_kind: CmsInputKind,
        has_alpha_extra: bool,
    ) -> Result<(), String> {
        let pixels = self.meta.width * self.meta.height;
        self.scratch_cms_out.resize(pixels * 3, 0.0);

        match (transform, input_kind) {
            (Some(xf), CmsInputKind::Rgb) => {
                xf.transform(&self.scratch_f32, &mut self.scratch_cms_out)
                    .map_err(|e| format!("Color transform failed: {e}"))?;
                for (rgb, out) in self
                    .scratch_cms_out
                    .chunks_exact(3)
                    .zip(dst.chunks_exact_mut(4))
                {
                    out[0] = f32_to_u8(rgb[0]);
                    out[1] = f32_to_u8(rgb[1]);
                    out[2] = f32_to_u8(rgb[2]);
                    out[3] = 255;
                }
            }
            (Some(xf), CmsInputKind::Rgba) => {
                self.scratch_cms_in.resize(pixels * 3, 0.0);
                for (src, rgb) in self
                    .scratch_f32
                    .chunks_exact(4)
                    .zip(self.scratch_cms_in.chunks_exact_mut(3))
                {
                    rgb[0] = src[0];
                    rgb[1] = src[1];
                    rgb[2] = src[2];
                }
                xf.transform(&self.scratch_cms_in, &mut self.scratch_cms_out)
                    .map_err(|e| format!("Color transform failed: {e}"))?;
                for ((rgb, src), out) in self
                    .scratch_cms_out
                    .chunks_exact(3)
                    .zip(self.scratch_f32.chunks_exact(4))
                    .zip(dst.chunks_exact_mut(4))
                {
                    let a = src[3].clamp(0.0, 1.0);
                    out[0] = f32_to_u8(rgb[0].clamp(0.0, 1.0) * a);
                    out[1] = f32_to_u8(rgb[1].clamp(0.0, 1.0) * a);
                    out[2] = f32_to_u8(rgb[2].clamp(0.0, 1.0) * a);
                    out[3] = f32_to_u8(a);
                }
            }
            (Some(xf), CmsInputKind::Gray) => {
                xf.transform(&self.scratch_f32, &mut self.scratch_cms_out)
                    .map_err(|e| format!("Color transform failed: {e}"))?;
                for (rgb, out) in self
                    .scratch_cms_out
                    .chunks_exact(3)
                    .zip(dst.chunks_exact_mut(4))
                {
                    out[0] = f32_to_u8(rgb[0]);
                    out[1] = f32_to_u8(rgb[1]);
                    out[2] = f32_to_u8(rgb[2]);
                    out[3] = 255;
                }
            }
            (Some(xf), CmsInputKind::GrayAlpha) => {
                self.scratch_cms_in.resize(pixels, 0.0);
                for (src, g) in self
                    .scratch_f32
                    .chunks_exact(2)
                    .zip(self.scratch_cms_in.iter_mut())
                {
                    *g = src[0];
                }
                xf.transform(&self.scratch_cms_in, &mut self.scratch_cms_out)
                    .map_err(|e| format!("Color transform failed: {e}"))?;
                for ((rgb, src), out) in self
                    .scratch_cms_out
                    .chunks_exact(3)
                    .zip(self.scratch_f32.chunks_exact(2))
                    .zip(dst.chunks_exact_mut(4))
                {
                    let a = src[1].clamp(0.0, 1.0);
                    out[0] = f32_to_u8(rgb[0].clamp(0.0, 1.0) * a);
                    out[1] = f32_to_u8(rgb[1].clamp(0.0, 1.0) * a);
                    out[2] = f32_to_u8(rgb[2].clamp(0.0, 1.0) * a);
                    out[3] = f32_to_u8(a);
                }
            }
            (Some(xf), CmsInputKind::Cmyk) => {
                // JXL CMYK stores 0 = max ink, 1 = no ink; ICC CMYK expects 0 = no ink, 1 = max ink.
                for v in &mut self.scratch_f32 {
                    *v = 1.0 - *v;
                }
                xf.transform(&self.scratch_f32, &mut self.scratch_cms_out)
                    .map_err(|e| format!("CMYK color transform failed: {e}"))?;
                if has_alpha_extra {
                    for ((rgb, &alpha), out) in self
                        .scratch_cms_out
                        .chunks_exact(3)
                        .zip(self.scratch_alpha.iter())
                        .zip(dst.chunks_exact_mut(4))
                    {
                        let a = alpha.clamp(0.0, 1.0);
                        out[0] = f32_to_u8(rgb[0].clamp(0.0, 1.0) * a);
                        out[1] = f32_to_u8(rgb[1].clamp(0.0, 1.0) * a);
                        out[2] = f32_to_u8(rgb[2].clamp(0.0, 1.0) * a);
                        out[3] = f32_to_u8(a);
                    }
                } else {
                    for (rgb, out) in self
                        .scratch_cms_out
                        .chunks_exact(3)
                        .zip(dst.chunks_exact_mut(4))
                    {
                        out[0] = f32_to_u8(rgb[0]);
                        out[1] = f32_to_u8(rgb[1]);
                        out[2] = f32_to_u8(rgb[2]);
                        out[3] = 255;
                    }
                }
            }
            (None, CmsInputKind::Rgba) => {
                for (src, out) in self.scratch_f32.chunks_exact(4).zip(dst.chunks_exact_mut(4)) {
                    let a = src[3].clamp(0.0, 1.0);
                    out[0] = f32_to_u8(src[0].clamp(0.0, 1.0) * a);
                    out[1] = f32_to_u8(src[1].clamp(0.0, 1.0) * a);
                    out[2] = f32_to_u8(src[2].clamp(0.0, 1.0) * a);
                    out[3] = f32_to_u8(a);
                }
            }
            (None, CmsInputKind::Rgb) => {
                for (src, out) in self.scratch_f32.chunks_exact(3).zip(dst.chunks_exact_mut(4)) {
                    out[0] = f32_to_u8(src[0]);
                    out[1] = f32_to_u8(src[1]);
                    out[2] = f32_to_u8(src[2]);
                    out[3] = 255;
                }
            }
            (None, CmsInputKind::Gray) => {
                for (&g, out) in self.scratch_f32.iter().zip(dst.chunks_exact_mut(4)) {
                    let v = f32_to_u8(g);
                    out[0] = v;
                    out[1] = v;
                    out[2] = v;
                    out[3] = 255;
                }
            }
            (None, CmsInputKind::GrayAlpha) => {
                for (src, out) in self.scratch_f32.chunks_exact(2).zip(dst.chunks_exact_mut(4)) {
                    let a = src[1].clamp(0.0, 1.0);
                    let v = f32_to_u8(src[0].clamp(0.0, 1.0) * a);
                    out[0] = v;
                    out[1] = v;
                    out[2] = v;
                    out[3] = f32_to_u8(a);
                }
            }
            (None, CmsInputKind::Cmyk) => {
                if has_alpha_extra {
                    for ((src, &alpha), out) in self
                        .scratch_f32
                        .chunks_exact(4)
                        .zip(self.scratch_alpha.iter())
                        .zip(dst.chunks_exact_mut(4))
                    {
                        // Fallback simple CMYK->RGB using JXL's 1-ink convention: R = C * K, etc.
                        let k = src[3].clamp(0.0, 1.0);
                        let a = alpha.clamp(0.0, 1.0);
                        out[0] = f32_to_u8(src[0].clamp(0.0, 1.0) * k * a);
                        out[1] = f32_to_u8(src[1].clamp(0.0, 1.0) * k * a);
                        out[2] = f32_to_u8(src[2].clamp(0.0, 1.0) * k * a);
                        out[3] = f32_to_u8(a);
                    }
                } else {
                    for (src, out) in self.scratch_f32.chunks_exact(4).zip(dst.chunks_exact_mut(4)) {
                        // Fallback simple CMYK->RGB using JXL's 1-ink convention: R = C * K, etc.
                        let k = src[3].clamp(0.0, 1.0);
                        out[0] = f32_to_u8(src[0].clamp(0.0, 1.0) * k);
                        out[1] = f32_to_u8(src[1].clamp(0.0, 1.0) * k);
                        out[2] = f32_to_u8(src[2].clamp(0.0, 1.0) * k);
                        out[3] = 255;
                    }
                }
            }
        }
        Ok(())
    }
}

fn throw_runtime(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/RuntimeException", msg);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_deedles_simpleimageviewer_jxl_JxlNative_nativeOpen(
    mut env: JNIEnv,
    _class: JClass,
    data: JByteArray,
    out_meta: JIntArray,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<jlong, String> {
        let bytes = env
            .convert_byte_array(&data)
            .map_err(|e| format!("Failed to read JXL byte array: {e}"))?;
        let session = JxlSession::open(bytes)?;
        let m = session.meta();
        let meta_vals = [
            m.width as i32,
            m.height as i32,
            m.color_space as i32,
            i32::from(m.is_f16),
            i32::from(m.is_animated),
            m.num_loops as i32,
            i32::from(m.has_alpha),
        ];
        env.set_int_array_region(&out_meta, 0, &meta_vals)
            .map_err(|e| format!("Failed to write JXL metadata array: {e}"))?;
        Ok(Box::into_raw(Box::new(session)) as jlong)
    }));

    match result {
        Ok(Ok(handle)) => handle,
        Ok(Err(msg)) => {
            throw_runtime(&mut env, &msg);
            0
        }
        Err(_) => {
            throw_runtime(&mut env, "Native JXL decoder panicked in nativeOpen");
            0
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_deedles_simpleimageviewer_jxl_JxlNative_nativeNextFrame(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    out_pixels: JByteBuffer,
    out_frame_meta: JIntArray,
) {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        if handle == 0 {
            return Err("JXL decoder session is closed".into());
        }
        let session = unsafe { &mut *(handle as *mut JxlSession) };
        let ptr = env
            .get_direct_buffer_address(&out_pixels)
            .map_err(|e| format!("Expected direct ByteBuffer: {e}"))?;
        let cap = env
            .get_direct_buffer_capacity(&out_pixels)
            .map_err(|e| format!("Failed to query ByteBuffer capacity: {e}"))?;
        if ptr.is_null() {
            return Err("Null direct ByteBuffer".into());
        }
        let dst = unsafe { std::slice::from_raw_parts_mut(ptr, cap) };
        let frame = session.decode_next_frame(dst)?;
        let meta_vals = [frame.duration_ms, i32::from(frame.has_more_frames)];
        env.set_int_array_region(&out_frame_meta, 0, &meta_vals)
            .map_err(|e| format!("Failed to write frame metadata: {e}"))?;
        Ok(())
    }));

    match result {
        Ok(Ok(())) => {}
        Ok(Err(msg)) => throw_runtime(&mut env, &msg),
        Err(_) => throw_runtime(&mut env, "Native JXL decoder panicked in nativeNextFrame"),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_deedles_simpleimageviewer_jxl_JxlNative_nativeClose(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        let _ = catch_unwind(AssertUnwindSafe(|| unsafe {
            drop(Box::from_raw(handle as *mut JxlSession));
        }));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fixture(name: &str) -> Vec<u8> {
        let path = format!("{}/testdata/{name}", env!("CARGO_MANIFEST_DIR"));
        std::fs::read(&path).unwrap_or_else(|e| panic!("failed to read {path}: {e}"))
    }

    fn pixel_rgba8(buf: &[u8], width: usize, x: usize, y: usize) -> [u8; 4] {
        let off = (y * width + x) * 4;
        [buf[off], buf[off + 1], buf[off + 2], buf[off + 3]]
    }

    #[test]
    fn decodes_still_srgb_quadrants() {
        let mut s = JxlSession::open(fixture("still_srgb.jxl")).unwrap();
        let m = s.meta();
        assert_eq!((m.width, m.height), (16, 16));
        assert_eq!(m.color_space, ColorSpaceId::Srgb);
        assert!(!m.is_f16);
        assert!(!m.is_animated);

        let mut buf = vec![0u8; s.expected_buffer_len()];
        let f = s.decode_next_frame(&mut buf).unwrap();
        assert!(!f.has_more_frames);
        assert_eq!(pixel_rgba8(&buf, 16, 2, 2), [255, 0, 0, 255]);
        assert_eq!(pixel_rgba8(&buf, 16, 12, 2), [0, 255, 0, 255]);
        assert_eq!(pixel_rgba8(&buf, 16, 2, 12), [0, 0, 255, 255]);
        assert_eq!(pixel_rgba8(&buf, 16, 12, 12), [255, 255, 0, 255]);
    }

    #[test]
    fn decodes_progressive_ac_and_dc_as_single_frame() {
        let mut s = JxlSession::open(fixture("progressive.jxl")).unwrap();
        let m = s.meta();
        assert_eq!((m.width, m.height), (64, 64));
        assert!(!m.is_animated);

        let mut buf = vec![0u8; s.expected_buffer_len()];
        let f = s.decode_next_frame(&mut buf).unwrap();
        assert!(!f.has_more_frames);

        // Lossy progressive decode: verify dominant colors in each quadrant.
        let tl = pixel_rgba8(&buf, 64, 8, 8);
        let tr = pixel_rgba8(&buf, 64, 56, 8);
        let bl = pixel_rgba8(&buf, 64, 8, 56);
        let br = pixel_rgba8(&buf, 64, 56, 56);
        assert!(tl[0] > 230 && tl[1] < 25 && tl[2] < 25, "tl={tl:?}");
        assert!(tr[0] < 25 && tr[1] > 230 && tr[2] < 25, "tr={tr:?}");
        assert!(bl[0] < 25 && bl[1] < 25 && bl[2] > 230, "bl={bl:?}");
        assert!(br[0] > 230 && br[1] > 230 && br[2] < 25, "br={br:?}");
    }

    #[test]
    fn truncated_progressive_does_not_hang() {
        let full = fixture("progressive.jxl");
        let truncated = full[..full.len() / 2].to_vec();
        if let Ok(mut s) = JxlSession::open(truncated) {
            let mut buf = vec![0u8; s.expected_buffer_len()];
            // Either flushes partial progressive output or returns a clean error — never hangs.
            let _ = s.decode_next_frame(&mut buf);
        }
    }

    #[test]
    fn streams_animated_frames_sequentially_and_loops() {
        let mut s = JxlSession::open(fixture("animated.jxl")).unwrap();
        let m = s.meta();
        assert_eq!((m.width, m.height), (16, 16));
        assert!(m.is_animated);
        assert_eq!(m.num_loops, 0);

        let mut buf = vec![0u8; s.expected_buffer_len()];
        let expected = [
            ([255, 0, 0, 255], 100, true),
            ([0, 255, 0, 255], 120, true),
            ([0, 0, 255, 255], 150, false),
        ];

        // Stream two complete loops sequentially.
        for _loop in 0..2 {
            for (rgba, dur, more) in expected {
                let f = s.decode_next_frame(&mut buf).unwrap();
                assert_eq!(f.duration_ms, dur);
                assert_eq!(f.has_more_frames, more);
                assert_eq!(pixel_rgba8(&buf, 16, 4, 4), rgba);
            }
        }
    }

    #[test]
    fn maps_bt709_display_p3_and_linear_srgb_accurately() {
        let bt709 = JxlSession::open(fixture("bt709.jxl")).unwrap();
        assert_eq!(bt709.meta().color_space, ColorSpaceId::Bt709);
        assert!(!bt709.meta().is_f16);

        let p3 = JxlSession::open(fixture("display_p3.jxl")).unwrap();
        assert_eq!(p3.meta().color_space, ColorSpaceId::DisplayP3);
        assert!(!p3.meta().is_f16);

        let mut linear = JxlSession::open(fixture("linear_srgb.jxl")).unwrap();
        assert_eq!(linear.meta().color_space, ColorSpaceId::LinearSrgb);
        assert!(linear.meta().is_f16);
        let mut buf = vec![0u8; linear.expected_buffer_len()];
        let f = linear.decode_next_frame(&mut buf).unwrap();
        assert!(!f.has_more_frames);
        // 128/255 ≈ 0.50196 in IEEE 754 binary16 (0x3804..0x3808).
        let r_f16 = u16::from_le_bytes([buf[0], buf[1]]);
        assert!((0x37f0..=0x3820).contains(&r_f16), "r_f16=0x{r_f16:04x}");
    }

    #[test]
    fn converts_gamma18_through_moxcms_to_srgb() {
        let mut s = JxlSession::open(fixture("gamma18.jxl")).unwrap();
        assert_eq!(s.meta().color_space, ColorSpaceId::Srgb);
        assert!(!s.meta().is_f16);

        let mut buf = vec![0u8; s.expected_buffer_len()];
        s.decode_next_frame(&mut buf).unwrap();
        let px = pixel_rgba8(&buf, 16, 4, 4);
        // Gamma 1.8 mid-gray 128/255 -> linear 0.2892 -> sRGB ~146 (not unconverted 128).
        assert!((143..=149).contains(&px[0]), "converted gamma18={px:?}");
        assert_eq!(px[0], px[1]);
        assert_eq!(px[1], px[2]);
        assert_eq!(px[3], 255);
    }

    #[test]
    fn premultiplies_semitransparent_alpha() {
        let mut s = JxlSession::open(fixture("alpha.jxl")).unwrap();
        assert!(s.meta().has_alpha);
        let mut buf = vec![0u8; s.expected_buffer_len()];
        s.decode_next_frame(&mut buf).unwrap();
        let px = pixel_rgba8(&buf, 16, 4, 4);
        // Straight (200, 100, 50, 128) premultiplied -> ~(100, 50, 25, 128).
        assert!((99..=101).contains(&px[0]), "px={px:?}");
        assert!((49..=51).contains(&px[1]), "px={px:?}");
        assert!((24..=26).contains(&px[2]), "px={px:?}");
        assert_eq!(px[3], 128);
    }

    #[test]
    fn rejects_invalid_data() {
        assert!(JxlSession::open(b"not a jxl file".to_vec()).is_err());
        assert!(JxlSession::open(Vec::new()).is_err());
    }

    #[test]
    fn retry_after_truncated_frame_error_marks_at_end_and_recovers_cleanly() {
        let full = fixture("still_srgb.jxl");
        // Truncate right after BasicInfo so open() succeeds but decode_next_frame() fails cleanly.
        let truncated = full[..full.len() - 4].to_vec();
        let mut s = JxlSession::open(truncated).expect("header should parse");
        let mut buf = vec![0u8; s.expected_buffer_len()];
        let first = s.decode_next_frame(&mut buf);
        assert!(first.is_err(), "expected truncated frame error, got {first:?}");
        assert!(s.at_end, "error must mark session for reset on retry");
        // Retrying should rewind cleanly and return an error rather than feeding a broken mid-frame decoder.
        let second = s.decode_next_frame(&mut buf);
        assert!(second.is_err(), "expected clean error on retry, got {second:?}");
        assert!(s.at_end);
    }

    #[test]
    fn cmyk_fallback_respects_alpha_extra_channel() {
        let mut s = JxlSession::open(fixture("still_srgb.jxl")).unwrap();
        let pixels = s.meta.width * s.meta.height;
        s.scratch_f32.clear();
        for _ in 0..pixels {
            s.scratch_f32.extend_from_slice(&[1.0, 0.5, 0.25, 0.8]);
        }
        s.scratch_alpha.clear();
        s.scratch_alpha.resize(pixels, 0.5);

        let mut buf = vec![0u8; pixels * 4];
        s.apply_cms_and_pack(&mut buf, None, CmsInputKind::Cmyk, true)
            .unwrap();
        // Straight RGB = (0.8, 0.4, 0.2), premultiplied by alpha = 0.5 -> (102, 51, 26, 128).
        assert_eq!(pixel_rgba8(&buf, s.meta.width, 0, 0), [102, 51, 26, 128]);

        s.apply_cms_and_pack(&mut buf, None, CmsInputKind::Cmyk, false)
            .unwrap();
        // Without alpha extra channel -> opaque (204, 102, 51, 255).
        assert_eq!(pixel_rgba8(&buf, s.meta.width, 0, 0), [204, 102, 51, 255]);
    }
}
