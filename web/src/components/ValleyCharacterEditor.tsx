// 像素角色外观编辑与渲染。

import { useEffect, useRef, useState } from 'react';
import { LOOK_NAMES } from '../lib/appearance';

const imageCache = new Map<string, Promise<HTMLImageElement>>();
function loadImage(path: string) {
  let promise = imageCache.get(path);
  if (!promise) {
    promise = new Promise((resolve, reject) => {
      const image = new Image(); image.onload = () => resolve(image);
      image.onerror = () => { imageCache.delete(path); reject(new Error('人物素材加载失败')); };
      image.src = path;
    });
    imageCache.set(path, promise);
  }
  return promise;
}

function lookPath(index: number) {
  const safe = Math.min(LOOK_NAMES.length - 1, Math.max(0, Number(index) || 0));
  return `/assets/character/looks/look-${safe + 1}.png`;
}

const CANVAS_SIZE = 256;

/** 整套造型立绘：素材本身是画好的人物，直接整张绘制即可保证对齐。 */
export function CharacterSprite({ value }: { value: number }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    let active = true; setError('');
    loadImage(lookPath(value))
      .then((image) => {
        if (!active || !canvas.current) return;
        const ctx = canvas.current.getContext('2d'); if (!ctx) return;
        ctx.imageSmoothingEnabled = false;
        ctx.clearRect(0, 0, CANVAS_SIZE, CANVAS_SIZE);
        const scale = CANVAS_SIZE / image.naturalHeight;
        const drawW = image.naturalWidth * scale;
        const drawH = CANVAS_SIZE;
        ctx.drawImage(image, (CANVAS_SIZE - drawW) / 2, 0, drawW, drawH);
      })
      .catch(reason => { if (active) setError(reason instanceof Error ? reason.message : '人物加载失败'); });
    return () => { active = false; };
  }, [value]);
  return error ? <p role="alert">{error}</p> : <canvas ref={canvas} width={CANVAS_SIZE} height={CANVAS_SIZE}
    data-appearance={value} className="valley-farmer-sprite" role="img" aria-label="Q版人物预览" />;
}

interface Props { value: number; onChange: (value: number) => void; name: string; role: string; previewOnly?: boolean; disabled?: boolean }
export default function ValleyCharacterEditor({ value, onChange, name, role, previewOnly = false, disabled = false }: Props) {
  const current = Math.min(LOOK_NAMES.length - 1, Math.max(0, value));

  return <aside className="valley-detailed-editor chibi-wardrobe-editor" aria-label="Q版人物装扮编辑">
    <div className="valley-editor-topline"><span>山谷衣橱</span><span>{previewOnly ? '试穿预览' : LOOK_NAMES[current]}</span></div>
    <div className="valley-farmer-stage"><span className="valley-stage-sun" aria-hidden="true" />
      <div className="valley-farmer-platform" /><CharacterSprite value={value} />
      <span className="valley-preview-name">{name || '山谷新朋友'}<small>{role}</small></span></div>
    <div className="wardrobe-item-grid" role="group" aria-label="造型单品">
      {LOOK_NAMES.map((label, index) => <button
        type="button" disabled={disabled} key={label} aria-label={`选择${label}`} aria-pressed={current === index}
        onClick={() => onChange(index)}>
        <span className="look-thumb" style={{ backgroundImage: `url(${lookPath(index)})` }} /><small>{label}</small></button>)}
    </div>
    <div className="valley-editor-actions"><button type="button" disabled={disabled} onClick={() => onChange(Math.floor(Math.random() * LOOK_NAMES.length))}>随机穿搭 ⚄</button>
      <button type="button" disabled={disabled} onClick={() => onChange(0)}>恢复默认</button></div>
  </aside>;
}
