// 工作台像素宠物的展示与交互。

import { useRef, useState } from 'react';
import { CharacterSprite } from './ValleyCharacterEditor';

interface Props { docked?: boolean; appearance: number; username?: string; displayName?: string }
interface Position { x: number; y: number }

export default function WorkspacePet({ docked = false, appearance, username, displayName }: Props) {
  const [position, setPosition] = useState<Position>(() => {
    try { return JSON.parse(localStorage.getItem('valley-pet:position') || 'null') || { x: 24, y: 24 }; }
    catch { return { x: 24, y: 24 }; }
  });
  const [collapsed, setCollapsed] = useState(() => docked || window.matchMedia('(max-width: 720px)').matches);
  const drag = useRef<{ startX: number; startY: number; originX: number; originY: number } | null>(null);

  const beginDrag = (event: React.PointerEvent<HTMLDivElement>) => {
    if ((event.target as HTMLElement).closest('button')) return;
    drag.current = { startX: event.clientX, startY: event.clientY, originX: position.x, originY: position.y };
    event.currentTarget.setPointerCapture(event.pointerId);
  };
  const moveDrag = (event: React.PointerEvent<HTMLDivElement>) => {
    if (!drag.current) return;
    const next = {
      x: Math.max(8, Math.min(window.innerWidth - 120, drag.current.originX - (event.clientX - drag.current.startX))),
      y: Math.max(8, Math.min(window.innerHeight - 150, drag.current.originY - (event.clientY - drag.current.startY))),
    };
    setPosition(next);
  };
  const endDrag = () => {
    drag.current = null;
    try { localStorage.setItem('valley-pet:position', JSON.stringify(position)); } catch { /* optional */ }
  };

  if (docked && collapsed) return <button className="pet-dock" type="button"
    aria-label="展开桌宠" title="展开桌宠" onClick={() => setCollapsed(false)}>
    <CharacterSprite value={appearance} />
  </button>;

  return <div className={`valley-workspace-pet ${collapsed ? 'collapsed' : ''}`}
    style={{ right: position.x, bottom: position.y }} onPointerDown={beginDrag} onPointerMove={moveDrag}
    onPointerUp={endDrag} onPointerCancel={endDrag} aria-label="工作台像素桌宠">
    <div className="pet-toolbar">
      <button type="button" title={collapsed ? '展开桌宠' : '收起桌宠'} onClick={() => setCollapsed(value => !value)}>{collapsed ? '♣' : '×'}</button>
    </div>
    {!collapsed && <>
      <span className="pet-name">{displayName || username || '山谷伙伴'}</span>
      <div className="pet-sprite"><CharacterSprite value={appearance} /></div>
      <span className="pet-shadow" />
      <small>拖动我</small>
    </>}
  </div>;
}
