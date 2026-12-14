// 在进程内合并使用同一幂等键的并发投递，并按有效期和容量清理结果。

export class IdempotentDeliveryCache {
  constructor({ ttlMs = 30 * 60 * 1000, maxSize = 5000 } = {}) {
    this.ttlMs = ttlMs;
    this.maxSize = maxSize;
    this.entries = new Map();
  }

  async run(key, action) {
    const now = Date.now();
    for (const [cachedKey, cached] of this.entries) {
      if (now - cached.createdAt > this.ttlMs) this.entries.delete(cachedKey);
    }
    const cached = this.entries.get(key);
    if (cached) return { result: await cached.promise, repeated: true };

    // 先登记 Promise，相同键的并发请求等待同一次投递。
    const promise = Promise.resolve().then(action);
    this.entries.set(key, { createdAt: now, promise });
    if (this.entries.size > this.maxSize) {
      const oldest = this.entries.keys().next().value;
      this.entries.delete(oldest);
    }
    try {
      return { result: await promise, repeated: false };
    } catch (error) {
      this.entries.delete(key);
      throw error;
    }
  }
}
