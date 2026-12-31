use crate::{
    cosine_similarity_f32, modality_boost_for_words, pretokenize_query, score_relevance_with_words,
    significant_query_words,
};
use rayon::prelude::*;
use serde_json::{json, Value};
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

static TEMP_FILE_SEQ: AtomicU64 = AtomicU64::new(1);

const MAGIC: &[u8; 4] = b"SLWS";
const FORMAT_VERSION: u8 = 2;
const LEGACY_FORMAT_VERSION: u8 = 1;

#[derive(Clone, Debug)]
pub struct WorkspaceHeader {
    pub workspace_id: String,
    pub name: String,
    pub embedder_id: String,
    pub dimension: usize,
    pub distance_metric: String,
    pub created_at_ms: u64,
    pub updated_at_ms: u64,
}

#[derive(Clone, Debug)]
pub struct WorkspaceChunk {
    pub id: String,
    pub document_id: String,
    pub document_name: String,
    pub chunk_index: u32,
    pub text: String,
    pub embedding: Vec<f32>,
    pub timestamp_ms: u64,
    pub content_fingerprint: Option<String>,
    pub section_heading: Option<String>,
    pub block_type: String,
    pub page_idx: Option<u32>,
    pub media_path: Option<String>,
}

#[derive(Clone, Debug)]
pub struct WorkspaceStore {
    pub header: WorkspaceHeader,
    pub chunks: Vec<WorkspaceChunk>,
}

#[derive(Clone, Debug)]
pub struct HybridSearchHit {
    pub chunk_id: String,
    pub document_id: String,
    pub document_name: String,
    pub chunk_index: u32,
    pub text: String,
    pub dense_score: f64,
    pub lexical_score: f64,
    pub hybrid_score: f64,
    pub section_heading: Option<String>,
    pub block_type: String,
    pub page_idx: Option<u32>,
    pub media_path: Option<String>,
}

fn now_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn write_u32(out: &mut Vec<u8>, v: u32) {
    out.extend_from_slice(&v.to_le_bytes());
}

fn write_u64(out: &mut Vec<u8>, v: u64) {
    out.extend_from_slice(&v.to_le_bytes());
}

fn write_str(out: &mut Vec<u8>, s: &str) {
    let bytes = s.as_bytes();
    write_u32(out, bytes.len() as u32);
    out.extend_from_slice(bytes);
}

fn write_opt_str(out: &mut Vec<u8>, s: Option<&str>) {
    match s {
        Some(val) => {
            out.push(1);
            write_str(out, val);
        }
        None => out.push(0),
    }
}

fn write_opt_u32(out: &mut Vec<u8>, v: Option<u32>) {
    match v {
        Some(val) => {
            out.push(1);
            write_u32(out, val);
        }
        None => out.push(0),
    }
}

struct SliceReader<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl<'a> SliceReader<'a> {
    fn new(bytes: &'a [u8]) -> Self {
        Self { bytes, pos: 0 }
    }

    fn take(&mut self, n: usize) -> Result<&'a [u8], String> {
        if self.pos + n > self.bytes.len() {
            return Err("Corrupt workspace file: unexpected EOF".into());
        }
        let slice = &self.bytes[self.pos..self.pos + n];
        self.pos += n;
        Ok(slice)
    }

    fn u8(&mut self) -> Result<u8, String> {
        Ok(self.take(1)?[0])
    }

    fn u32(&mut self) -> Result<u32, String> {
        let s = self.take(4)?;
        Ok(u32::from_le_bytes([s[0], s[1], s[2], s[3]]))
    }

    fn u64(&mut self) -> Result<u64, String> {
        let s = self.take(8)?;
        Ok(u64::from_le_bytes([
            s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7],
        ]))
    }

    fn string(&mut self) -> Result<String, String> {
        let len = self.u32()? as usize;
        let bytes = self.take(len)?;
        std::str::from_utf8(bytes)
            .map(str::to_owned)
            .map_err(|e| format!("Corrupt workspace UTF-8: {e}"))
    }

    fn opt_string(&mut self) -> Result<Option<String>, String> {
        if self.u8()? == 0 {
            Ok(None)
        } else {
            Ok(Some(self.string()?))
        }
    }

    fn opt_u32(&mut self) -> Result<Option<u32>, String> {
        if self.u8()? == 0 {
            Ok(None)
        } else {
            Ok(Some(self.u32()?))
        }
    }

    fn f32_vec(&mut self, count: usize) -> Result<Vec<f32>, String> {
        let raw = self.take(count.saturating_mul(4))?;
        let mut out = Vec::with_capacity(count);
        for chunk in raw.chunks_exact(4) {
            let v = f32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]);
            if !v.is_finite() {
                return Err("Corrupt workspace embedding: non-finite float".into());
            }
            out.push(v);
        }
        Ok(out)
    }
}

impl WorkspaceStore {
    pub fn encode_binary(&self) -> Vec<u8> {
        let meta = json!({
            "workspaceId": self.header.workspace_id,
            "name": self.header.name,
            "embedderId": self.header.embedder_id,
            "dimension": self.header.dimension,
            "distanceMetric": self.header.distance_metric,
            "createdAtMs": self.header.created_at_ms,
            "updatedAtMs": self.header.updated_at_ms,
        })
        .to_string();

        let mut buf = Vec::with_capacity(128 + meta.len() + self.chunks.len() * 256);
        buf.extend_from_slice(MAGIC);
        buf.push(FORMAT_VERSION);
        write_str(&mut buf, &meta);
        write_u32(&mut buf, self.chunks.len() as u32);
        for c in &self.chunks {
            write_str(&mut buf, &c.id);
            write_str(&mut buf, &c.document_id);
            write_str(&mut buf, &c.document_name);
            write_u32(&mut buf, c.chunk_index);
            write_str(&mut buf, &c.text);
            write_u64(&mut buf, c.timestamp_ms);
            write_opt_str(&mut buf, c.content_fingerprint.as_deref());
            write_opt_str(&mut buf, c.section_heading.as_deref());
            let b_type = if c.block_type.trim().is_empty() {
                "text"
            } else {
                c.block_type.as_str()
            };
            write_str(&mut buf, b_type);
            write_opt_u32(&mut buf, c.page_idx);
            write_opt_str(&mut buf, c.media_path.as_deref());
            write_u32(&mut buf, c.embedding.len() as u32);
            for &val in &c.embedding {
                buf.extend_from_slice(&val.to_le_bytes());
            }
        }
        buf
    }

    pub fn decode_binary(bytes: &[u8]) -> Result<Self, String> {
        let mut r = SliceReader::new(bytes);
        let magic = r.take(4)?;
        if magic != MAGIC {
            return Err("Invalid workspace magic header".into());
        }
        let version = r.u8()?;
        if version != FORMAT_VERSION && version != LEGACY_FORMAT_VERSION {
            return Err(format!("Unsupported workspace binary version: {version}"));
        }
        let meta_str = r.string()?;
        let meta: Value = serde_json::from_str(&meta_str)
            .map_err(|e| format!("Corrupt workspace metadata JSON: {e}"))?;
        let dimension = meta
            .get("dimension")
            .and_then(|v| v.as_u64())
            .filter(|&d| d > 0)
            .ok_or_else(|| "Workspace metadata missing valid dimension".to_owned())?
            as usize;
        let header = WorkspaceHeader {
            workspace_id: meta
                .get("workspaceId")
                .and_then(|v| v.as_str())
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "Workspace metadata missing workspaceId".to_owned())?
                .to_owned(),
            name: meta
                .get("name")
                .and_then(|v| v.as_str())
                .unwrap_or("Workspace")
                .to_owned(),
            embedder_id: meta
                .get("embedderId")
                .and_then(|v| v.as_str())
                .filter(|s| !s.is_empty())
                .ok_or_else(|| "Workspace metadata missing embedderId".to_owned())?
                .to_owned(),
            dimension,
            distance_metric: meta
                .get("distanceMetric")
                .and_then(|v| v.as_str())
                .unwrap_or("cosine")
                .to_owned(),
            created_at_ms: meta.get("createdAtMs").and_then(|v| v.as_u64()).unwrap_or(0),
            updated_at_ms: meta.get("updatedAtMs").and_then(|v| v.as_u64()).unwrap_or(0),
        };

        let chunk_count = r.u32()? as usize;
        let mut chunks = Vec::with_capacity(chunk_count.min(100_000));
        for _ in 0..chunk_count {
            let id = r.string()?;
            let document_id = r.string()?;
            let document_name = r.string()?;
            let chunk_index = r.u32()?;
            let text = r.string()?;
            let timestamp_ms = r.u64()?;
            let content_fingerprint = r.opt_string()?;
            let (section_heading, block_type, page_idx, media_path) = if version >= 2 {
                let sh = r.opt_string()?;
                let bt = r.string()?;
                let normalized_bt = if bt.trim().is_empty() {
                    "text".to_owned()
                } else {
                    bt.trim().to_ascii_lowercase()
                };
                let pi = r.opt_u32()?;
                let mp = r.opt_string()?;
                (sh, normalized_bt, pi, mp)
            } else {
                (None, "text".to_owned(), None, None)
            };
            let emb_len = r.u32()? as usize;
            if emb_len != header.dimension {
                return Err(format!(
                    "IncompatibleVectorStoreException: chunk vector dimension {} does not match header dimension {}",
                    emb_len, header.dimension
                ));
            }
            let embedding = r.f32_vec(emb_len)?;
            chunks.push(WorkspaceChunk {
                id,
                document_id,
                document_name,
                chunk_index,
                text,
                embedding,
                timestamp_ms,
                content_fingerprint,
                section_heading,
                block_type,
                page_idx,
                media_path,
            });
        }
        Ok(Self { header, chunks })
    }

    pub fn load_from_path(path: &Path) -> Result<Self, String> {
        let mut file = fs::File::open(path).map_err(|e| format!("Failed to open workspace: {e}"))?;
        let mut bytes = Vec::new();
        file.read_to_end(&mut bytes)
            .map_err(|e| format!("Failed to read workspace: {e}"))?;
        Self::decode_binary(&bytes)
    }

    pub fn save_to_path(&self, path: &Path) -> Result<(), String> {
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)
                .map_err(|e| format!("Failed to create workspace dir: {e}"))?;
        }
        let encoded = self.encode_binary();
        let tmp_path = temp_sibling_path(path);
        let write_res = (|| -> Result<(), String> {
            let mut f = fs::File::create(&tmp_path)
                .map_err(|e| format!("Failed to create temp workspace file: {e}"))?;
            f.write_all(&encoded)
                .and_then(|_| f.sync_all())
                .map_err(|e| format!("Failed to write temp workspace file: {e}"))
        })();
        if let Err(err) = write_res {
            let _ = fs::remove_file(&tmp_path);
            return Err(err);
        }
        if path.exists() {
            // Atomic replacement across platforms (Windows rename requires target removed or replace).
            #[cfg(windows)]
            let _ = fs::remove_file(path);
        }
        if let Err(err) = fs::rename(&tmp_path, path) {
            let _ = fs::remove_file(&tmp_path);
            return Err(format!("Failed to commit workspace file: {err}"));
        }
        Ok(())
    }

    pub fn check_compatibility(
        &self,
        expected_embedder_id: &str,
        expected_dimension: usize,
    ) -> Result<(), String> {
        if !expected_embedder_id.is_empty() && self.header.embedder_id != expected_embedder_id {
            return Err(format!(
                "EmbedderMismatchException: Workspace '{}' uses embedder '{}' (dim {}), expected '{}' (dim {}). Re-index required.",
                self.header.name,
                self.header.embedder_id,
                self.header.dimension,
                expected_embedder_id,
                expected_dimension
            ));
        }
        if expected_dimension > 0 && self.header.dimension != expected_dimension {
            return Err(format!(
                "EmbedderMismatchException: Workspace '{}' has vector dimension {}, expected {}. Re-index required.",
                self.header.name, self.header.dimension, expected_dimension
            ));
        }
        Ok(())
    }

    pub fn hybrid_search(
        &self,
        query: &str,
        query_embedding: &[f32],
        top_k: usize,
        min_score: f64,
        vector_weight: f64,
    ) -> Result<Vec<HybridSearchHit>, String> {
        if self.chunks.is_empty() || top_k == 0 {
            return Ok(Vec::new());
        }
        if !query_embedding.is_empty() && query_embedding.len() != self.header.dimension {
            return Err(format!(
                "EmbedderMismatchException: Query vector dim {} != workspace dim {}",
                query_embedding.len(),
                self.header.dimension
            ));
        }

        let w_vec = if query_embedding.is_empty() {
            0.0
        } else {
            vector_weight.clamp(0.0, 1.0)
        };
        let w_lex = 1.0 - w_vec;
        let trim_query = query.trim();
        let query_words = if trim_query.is_empty() {
            Vec::new()
        } else {
            pretokenize_query(trim_query)
        };
        let modality_words = if trim_query.is_empty() {
            Vec::new()
        } else {
            significant_query_words(trim_query)
        };

        let mut scored: Vec<HybridSearchHit> = self
            .chunks
            .par_iter()
            .filter_map(|chunk| {
                let dense = if !query_embedding.is_empty() {
                    (cosine_similarity_f32(query_embedding, &chunk.embedding) as f64).clamp(0.0, 1.0)
                } else {
                    0.0
                };
                let lexical = if !query_words.is_empty() {
                    score_relevance_with_words(&query_words, &chunk.text).clamp(0.0, 1.0)
                } else {
                    0.0
                };
                let base_hybrid = (w_vec * dense + w_lex * lexical).clamp(0.0, 1.0);
                let boost = modality_boost_for_words(&modality_words, &chunk.block_type, base_hybrid);
                let hybrid = (base_hybrid + boost).clamp(0.0, 1.0);
                if hybrid >= min_score {
                    Some(HybridSearchHit {
                        chunk_id: chunk.id.clone(),
                        document_id: chunk.document_id.clone(),
                        document_name: chunk.document_name.clone(),
                        chunk_index: chunk.chunk_index,
                        text: chunk.text.clone(),
                        dense_score: dense,
                        lexical_score: lexical,
                        hybrid_score: hybrid,
                        section_heading: chunk.section_heading.clone(),
                        block_type: chunk.block_type.clone(),
                        page_idx: chunk.page_idx,
                        media_path: chunk.media_path.clone(),
                    })
                } else {
                    None
                }
            })
            .collect();

        scored.sort_by(|a, b| {
            b.hybrid_score
                .total_cmp(&a.hybrid_score)
                .then_with(|| a.chunk_index.cmp(&b.chunk_index))
                .then_with(|| a.chunk_id.cmp(&b.chunk_id))
        });
        scored.truncate(top_k);
        Ok(scored)
    }
}

fn temp_sibling_path(path: &Path) -> PathBuf {
    let name = path
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("workspace.slws");
    let seq = TEMP_FILE_SEQ.fetch_add(1, Ordering::Relaxed);
    path.with_file_name(format!("{name}.{}.{seq}.tmp", std::process::id()))
}

pub fn dispatch_workspace_call(fn_name: &str, arr: &[Value]) -> Result<Option<Value>, String> {
    match fn_name {
        "workspaceReadMeta" => {
            let path_str = arr.first().and_then(|v| v.as_str()).ok_or("Missing path")?;
            let expected_emb = arr.get(1).and_then(|v| v.as_str()).unwrap_or("");
            let expected_dim = arr.get(2).and_then(|v| v.as_u64()).unwrap_or(0) as usize;
            let store = WorkspaceStore::load_from_path(Path::new(path_str))
                .map_err(|e| format!("IllegalStateException: {e}"))?;
            let compat = store.check_compatibility(expected_emb, expected_dim);
            let doc_ids: std::collections::HashSet<&str> =
                store.chunks.iter().map(|c| c.document_id.as_str()).collect();
            let res = json!({
                "workspaceId": store.header.workspace_id,
                "name": store.header.name,
                "embedderId": store.header.embedder_id,
                "dimension": store.header.dimension,
                "distanceMetric": store.header.distance_metric,
                "createdAtMs": store.header.created_at_ms,
                "updatedAtMs": store.header.updated_at_ms,
                "documentCount": doc_ids.len(),
                "chunkCount": store.chunks.len(),
                "compatible": compat.is_ok(),
                "mismatchReason": compat.err()
            });
            Ok(Some(json!({ "ok": res.to_string() })))
        }
        "workspaceUpsertChunks" => {
            let path_str = arr.first().and_then(|v| v.as_str()).ok_or("Missing path")?;
            let workspace_id = arr.get(1).and_then(|v| v.as_str()).unwrap_or("");
            let name = arr.get(2).and_then(|v| v.as_str()).unwrap_or("Workspace");
            let embedder_id = arr.get(3).and_then(|v| v.as_str()).unwrap_or("");
            let dimension = arr.get(4).and_then(|v| v.as_u64()).unwrap_or(0) as usize;
            let distance_metric = arr.get(5).and_then(|v| v.as_str()).unwrap_or("cosine");
            let chunks_json = arr.get(6).and_then(|v| v.as_str()).unwrap_or("[]");
            let replace_doc_id = arr.get(7).and_then(|v| v.as_str()).filter(|s| !s.is_empty());
            let allow_reembed_header = arr.get(8).and_then(|v| v.as_bool()).unwrap_or(false);

            if workspace_id.is_empty() || embedder_id.is_empty() || dimension == 0 {
                return Err("IllegalArgumentException: Invalid workspace header arguments".into());
            }

            let parsed_chunks: Value = serde_json::from_str(chunks_json)
                .map_err(|e| format!("IllegalArgumentException: Invalid chunks JSON: {e}"))?;
            let incoming_arr = parsed_chunks
                .as_array()
                .ok_or("IllegalArgumentException: chunks JSON must be an array")?;

            let mut incoming = Vec::with_capacity(incoming_arr.len());
            for item in incoming_arr {
                let emb_arr = item
                    .get("embedding")
                    .and_then(|v| v.as_array())
                    .ok_or("IllegalArgumentException: chunk missing embedding")?;
                if emb_arr.len() != dimension {
                    return Err(format!(
                        "IllegalArgumentException: chunk embedding dim {} != header dim {}",
                        emb_arr.len(),
                        dimension
                    ));
                }
                let mut vec = Vec::with_capacity(dimension);
                for x in emb_arr {
                    let f = x.as_f64().ok_or("IllegalArgumentException: non-numeric embedding")? as f32;
                    if !f.is_finite() {
                        return Err("IllegalArgumentException: non-finite embedding value".into());
                    }
                    vec.push(f);
                }
                incoming.push(WorkspaceChunk {
                    id: item.get("id").and_then(|v| v.as_str()).unwrap_or("").to_owned(),
                    document_id: item.get("documentId").and_then(|v| v.as_str()).unwrap_or("").to_owned(),
                    document_name: item.get("documentName").and_then(|v| v.as_str()).unwrap_or("").to_owned(),
                    chunk_index: item.get("chunkIndex").and_then(|v| v.as_u64()).unwrap_or(0) as u32,
                    text: item.get("text").and_then(|v| v.as_str()).unwrap_or("").to_owned(),
                    embedding: vec,
                    timestamp_ms: item.get("timestamp").and_then(|v| v.as_u64()).unwrap_or_else(now_ms),
                    content_fingerprint: item.get("contentFingerprint").and_then(|v| v.as_str()).map(str::to_owned),
                    section_heading: item
                        .get("sectionHeading")
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.is_empty())
                        .map(str::to_owned),
                    block_type: item
                        .get("blockType")
                        .and_then(|v| v.as_str())
                        .map(|s| s.trim().to_ascii_lowercase())
                        .filter(|s| !s.is_empty())
                        .unwrap_or_else(|| "text".to_owned()),
                    page_idx: item
                        .get("pageIdx")
                        .and_then(|v| v.as_u64())
                        .map(|n| n as u32),
                    media_path: item
                        .get("mediaPath")
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.is_empty())
                        .map(str::to_owned),
                });
            }

            let path = Path::new(path_str);
            let now = now_ms();
            let mut store = if path.exists() {
                let mut existing = WorkspaceStore::load_from_path(path)
                    .map_err(|e| format!("IllegalStateException: {e}"))?;
                if !allow_reembed_header {
                    existing
                        .check_compatibility(embedder_id, dimension)
                        .map_err(|e| format!("IllegalStateException: {e}"))?;
                } else {
                    existing.chunks.clear();
                    existing.header.embedder_id = embedder_id.to_owned();
                    existing.header.dimension = dimension;
                    existing.header.distance_metric = distance_metric.to_owned();
                }
                existing.header.name = name.to_owned();
                existing.header.updated_at_ms = now;
                existing
            } else {
                WorkspaceStore {
                    header: WorkspaceHeader {
                        workspace_id: workspace_id.to_owned(),
                        name: name.to_owned(),
                        embedder_id: embedder_id.to_owned(),
                        dimension,
                        distance_metric: distance_metric.to_owned(),
                        created_at_ms: now,
                        updated_at_ms: now,
                    },
                    chunks: Vec::new(),
                }
            };

            if let Some(doc_id) = replace_doc_id {
                store.chunks.retain(|c| c.document_id != doc_id);
            }
            store.chunks.extend(incoming);
            store
                .save_to_path(path)
                .map_err(|e| format!("IllegalStateException: {e}"))?;
            Ok(Some(json!({ "ok": store.chunks.len() as i64 })))
        }
        "workspaceRemoveDocument" => {
            let path_str = arr.first().and_then(|v| v.as_str()).ok_or("Missing path")?;
            let doc_id = arr.get(1).and_then(|v| v.as_str()).unwrap_or("");
            let path = Path::new(path_str);
            if !path.exists() {
                return Ok(Some(json!({ "ok": false })));
            }
            let mut store = WorkspaceStore::load_from_path(path)
                .map_err(|e| format!("IllegalStateException: {e}"))?;
            let before = store.chunks.len();
            store.chunks.retain(|c| c.document_id != doc_id);
            let removed = store.chunks.len() < before;
            if removed {
                store.header.updated_at_ms = now_ms();
                store
                    .save_to_path(path)
                    .map_err(|e| format!("IllegalStateException: {e}"))?;
            }
            Ok(Some(json!({ "ok": removed })))
        }
        "workspaceListDocuments" => {
            let path_str = arr.first().and_then(|v| v.as_str()).ok_or("Missing path")?;
            let path = Path::new(path_str);
            if !path.exists() {
                return Ok(Some(json!({ "ok": "[]" })));
            }
            let store = WorkspaceStore::load_from_path(path)
                .map_err(|e| format!("IllegalStateException: {e}"))?;
            let mut by_doc: std::collections::HashMap<&str, (&str, usize, usize, u64, Option<&str>)> =
                std::collections::HashMap::new();
            for c in &store.chunks {
                let entry = by_doc.entry(c.document_id.as_str()).or_insert((
                    c.document_name.as_str(),
                    0,
                    0,
                    c.timestamp_ms,
                    c.content_fingerprint.as_deref(),
                ));
                entry.1 += 1;
                entry.2 += c.text.len();
            }
            let mut docs: Vec<Value> = by_doc
                .into_iter()
                .map(|(doc_id, (doc_name, count, chars, ts, fp))| {
                    json!({
                        "documentId": doc_id,
                        "documentName": doc_name,
                        "chunkCount": count,
                        "totalChars": chars,
                        "addedAt": ts,
                        "contentFingerprint": fp
                    })
                })
                .collect();
            docs.sort_by(|a, b| {
                b.get("addedAt")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(0)
                    .cmp(&a.get("addedAt").and_then(|v| v.as_u64()).unwrap_or(0))
            });
            Ok(Some(json!({ "ok": Value::Array(docs).to_string() })))
        }
        "workspaceHybridSearch" => {
            let path_str = arr.first().and_then(|v| v.as_str()).ok_or("Missing path")?;
            let query = arr.get(1).and_then(|v| v.as_str()).unwrap_or("");
            let emb_json = arr.get(2).and_then(|v| v.as_str()).unwrap_or("[]");
            let expected_emb = arr.get(3).and_then(|v| v.as_str()).unwrap_or("");
            let expected_dim = arr.get(4).and_then(|v| v.as_u64()).unwrap_or(0) as usize;
            let top_k = arr.get(5).and_then(|v| v.as_u64()).unwrap_or(4) as usize;
            let min_score = arr.get(6).and_then(|v| v.as_f64()).unwrap_or(0.2);
            let vector_weight = arr.get(7).and_then(|v| v.as_f64()).unwrap_or(0.72);

            let path = Path::new(path_str);
            if !path.exists() {
                return Ok(Some(json!({ "ok": "[]" })));
            }
            let store = WorkspaceStore::load_from_path(path)
                .map_err(|e| format!("IllegalStateException: {e}"))?;
            store
                .check_compatibility(expected_emb, expected_dim)
                .map_err(|e| format!("IllegalStateException: {e}"))?;

            let q_vec: Vec<f32> = serde_json::from_str(emb_json)
                .map_err(|e| format!("IllegalArgumentException: Invalid query vector JSON: {e}"))?;
            let hits = store
                .hybrid_search(query, &q_vec, top_k, min_score, vector_weight)
                .map_err(|e| format!("IllegalStateException: {e}"))?;

            let out_json: Vec<Value> = hits
                .into_iter()
                .map(|h| {
                    json!({
                        "chunkId": h.chunk_id,
                        "documentId": h.document_id,
                        "documentName": h.document_name,
                        "chunkIndex": h.chunk_index,
                        "text": h.text,
                        "denseScore": h.dense_score,
                        "lexicalScore": h.lexical_score,
                        "hybridScore": h.hybrid_score,
                        "sectionHeading": h.section_heading,
                        "blockType": h.block_type,
                        "pageIdx": h.page_idx,
                        "mediaPath": h.media_path
                    })
                })
                .collect();
            Ok(Some(json!({ "ok": Value::Array(out_json).to_string() })))
        }
        "workspaceExportSnapshot" => {
            let path_str = arr.first().and_then(|v| v.as_str()).ok_or("Missing path")?;
            let store = WorkspaceStore::load_from_path(Path::new(path_str))
                .map_err(|e| format!("IllegalStateException: {e}"))?;
            let chunks_json: Vec<Value> = store
                .chunks
                .iter()
                .map(|c| {
                    json!({
                        "id": c.id,
                        "documentId": c.document_id,
                        "documentName": c.document_name,
                        "chunkIndex": c.chunk_index,
                        "text": c.text,
                        "timestamp": c.timestamp_ms,
                        "contentFingerprint": c.content_fingerprint,
                        "sectionHeading": c.section_heading,
                        "blockType": c.block_type,
                        "pageIdx": c.page_idx,
                        "mediaPath": c.media_path,
                        "embedding": c.embedding
                    })
                })
                .collect();
            let snapshot = json!({
                "workspaceId": store.header.workspace_id,
                "name": store.header.name,
                "embedderId": store.header.embedder_id,
                "dimension": store.header.dimension,
                "distanceMetric": store.header.distance_metric,
                "createdAtMs": store.header.created_at_ms,
                "updatedAtMs": store.header.updated_at_ms,
                "chunks": chunks_json
            });
            Ok(Some(json!({ "ok": snapshot.to_string() })))
        }
        _ => Ok(None),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::embed_universal;

    #[test]
    fn binary_roundtrip_and_embedder_mismatch_detection() {
        let dir = std::env::temp_dir().join("solus_rag_ws_test");
        let _ = fs::create_dir_all(&dir);
        let file_path = dir.join("ws_roundtrip.slws");
        let _ = fs::remove_file(&file_path);

        let vec_a: Vec<f32> = embed_universal("Rust zero copy binary store", 64)
            .into_iter()
            .map(|v| v as f32)
            .collect();
        let store = WorkspaceStore {
            header: WorkspaceHeader {
                workspace_id: "ws-1".into(),
                name: "Systems Notes".into(),
                embedder_id: "potion-base-2M".into(),
                dimension: 64,
                distance_metric: "cosine".into(),
                created_at_ms: 1000,
                updated_at_ms: 2000,
            },
            chunks: vec![WorkspaceChunk {
                id: "c1".into(),
                document_id: "d1".into(),
                document_name: "notes.txt".into(),
                chunk_index: 0,
                text: "Rust zero copy binary workspace store with potion embeddings.".into(),
                embedding: vec_a.clone(),
                timestamp_ms: 1500,
                content_fingerprint: Some("fp-1".into()),
                section_heading: Some("1. Storage Architecture".into()),
                block_type: "image".into(),
                page_idx: Some(2),
                media_path: Some("/data/user/0/app/files/workspaces/ws-1/media/d1/page_3_fig_1.jpg".into()),
            }],
        };

        store.save_to_path(&file_path).unwrap();
        let loaded = WorkspaceStore::load_from_path(&file_path).unwrap();
        assert_eq!(loaded.header.workspace_id, "ws-1");
        assert_eq!(loaded.header.embedder_id, "potion-base-2M");
        assert_eq!(loaded.header.dimension, 64);
        assert_eq!(loaded.chunks.len(), 1);
        assert_eq!(loaded.chunks[0].embedding, vec_a);
        assert_eq!(loaded.chunks[0].section_heading.as_deref(), Some("1. Storage Architecture"));
        assert_eq!(loaded.chunks[0].block_type, "image");
        assert_eq!(loaded.chunks[0].page_idx, Some(2));
        assert!(loaded.chunks[0].media_path.as_deref().unwrap().ends_with("page_3_fig_1.jpg"));

        // Compatibility checks catch embedder & dimension upgrades without crashing.
        assert!(loaded.check_compatibility("potion-base-2M", 64).is_ok());
        let mismatch = loaded.check_compatibility("universal-fnv1a-384", 384).unwrap_err();
        assert!(mismatch.contains("EmbedderMismatchException"));
        assert!(mismatch.contains("potion-base-2M"));

        let _ = fs::remove_file(&file_path);
    }

    #[test]
    fn hybrid_search_combines_vector_and_lexical_ranking() {
        let q_vec: Vec<f32> = embed_universal("Vulkan GPU shader pipeline", 64)
            .into_iter()
            .map(|v| v as f32)
            .collect();
        let irrelevant_vec = vec![0.0_f32; 64];

        let store = WorkspaceStore {
            header: WorkspaceHeader {
                workspace_id: "ws-hybrid".into(),
                name: "GPU Docs".into(),
                embedder_id: "potion-base-2M".into(),
                dimension: 64,
                distance_metric: "cosine".into(),
                created_at_ms: 1,
                updated_at_ms: 1,
            },
            chunks: vec![
                WorkspaceChunk {
                    id: "c0".into(),
                    document_id: "d1".into(),
                    document_name: "cooking.txt".into(),
                    chunk_index: 0,
                    text: "Boil pasta for ten minutes in salted water.".into(),
                    embedding: irrelevant_vec,
                    timestamp_ms: 1,
                    content_fingerprint: None,
                    section_heading: None,
                    block_type: "text".into(),
                    page_idx: None,
                    media_path: None,
                },
                WorkspaceChunk {
                    id: "c1".into(),
                    document_id: "d2".into(),
                    document_name: "vulkan.md".into(),
                    chunk_index: 0,
                    text: "Vulkan compute shader pipeline dispatches GPU matrix kernels.".into(),
                    embedding: q_vec.clone(),
                    timestamp_ms: 2,
                    content_fingerprint: None,
                    section_heading: Some("Compute Pipeline".into()),
                    block_type: "text".into(),
                    page_idx: Some(0),
                    media_path: None,
                },
            ],
        };

        let hits = store
            .hybrid_search("Vulkan GPU shader pipeline", &q_vec, 2, 0.25, 0.72)
            .unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].document_name, "vulkan.md");
        assert!(hits[0].dense_score > 0.99);
        assert!(hits[0].lexical_score > 0.5);
        assert!(hits[0].hybrid_score > 0.7);
        assert_eq!(hits[0].section_heading.as_deref(), Some("Compute Pipeline"));
    }

    #[test]
    fn modality_boost_promotes_matching_figure_in_hybrid_search() {
        let shared_vec: Vec<f32> = embed_universal("Vulkan latency throughput", 64)
            .into_iter()
            .map(|v| v as f32)
            .collect();
        let store = WorkspaceStore {
            header: WorkspaceHeader {
                workspace_id: "ws-mod".into(),
                name: "Charts".into(),
                embedder_id: "potion-base-2M".into(),
                dimension: 64,
                distance_metric: "cosine".into(),
                created_at_ms: 1,
                updated_at_ms: 1,
            },
            chunks: vec![
                WorkspaceChunk {
                    id: "c-text".into(),
                    document_id: "d1".into(),
                    document_name: "report.pdf".into(),
                    chunk_index: 0,
                    text: "Vulkan latency throughput measurement summary.".into(),
                    embedding: shared_vec.clone(),
                    timestamp_ms: 1,
                    content_fingerprint: None,
                    section_heading: Some("Benchmarks".into()),
                    block_type: "text".into(),
                    page_idx: Some(0),
                    media_path: None,
                },
                WorkspaceChunk {
                    id: "c-img".into(),
                    document_id: "d1".into(),
                    document_name: "report.pdf".into(),
                    chunk_index: 1,
                    text: "[Page 2, Figure] Vulkan latency throughput benchmark comparison.".into(),
                    embedding: shared_vec.clone(),
                    timestamp_ms: 1,
                    content_fingerprint: None,
                    section_heading: Some("Benchmarks".into()),
                    block_type: "image".into(),
                    page_idx: Some(1),
                    media_path: Some("/tmp/fig1.jpg".into()),
                },
            ],
        };
        let hits = store
            .hybrid_search("chart of Vulkan latency throughput", &shared_vec, 2, 0.25, 0.72)
            .unwrap();
        assert_eq!(hits.len(), 2);
        assert_eq!(hits[0].chunk_id, "c-img");
        assert_eq!(hits[0].block_type, "image");
        assert_eq!(hits[0].media_path.as_deref(), Some("/tmp/fig1.jpg"));
    }
}
