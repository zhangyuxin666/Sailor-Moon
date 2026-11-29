export interface Generation {
  mode?: string;
  fallback_reason?: string;
  retrieval_status?: string;
  embedding_profile?: string;
  pending_fields?: string[];
  sources?: Array<{ id: string; source: string; version: number; excerpt?: string }>;
}
