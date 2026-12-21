// 使用与山谷衣橱相同的像素格绘制登录方式图标。
const methods = [
  {
    id: 'password', label: '密码登录',
    icon: <>
      <path fill="#58351f" d="M6 1h4v1h1v1h1v3h2v8h-1v1H3v-1H2V6h2V3h1V2h1zM7 4v2h2V4z" fillRule="evenodd" />
      <path fill="#c0d4cf" d="M6 2h4v1h1v3h-1V3H6v3H5V3h1z" />
      <path fill="#d67b24" d="M3 7h10v7H3z" />
      <path fill="#ffc846" d="M3 7h9v6H3z" />
      <path fill="#fff4a3" d="M3 7h9v1H4v2H3z" />
      <path fill="#693b23" d="M7 9h2v3H7z" />
    </>,
  },
  {
    id: 'phone', label: '手机号登录',
    icon: <>
      <path fill="#503523" d="M4 0h8v1h1v14h-1v1H4v-1H3V1h1z" />
      <path fill="#91705a" d="M4 1h8v14H4z" />
      <path fill="#362b28" d="M4 2h8v11H4z" />
      <path fill="#58a7bb" d="M5 3h6v9H5z" />
      <path fill="#98deeb" d="M5 3h6v2h-1v1H9v1H8v1H7v1H6v1H5z" />
      <path fill="#f3ffff" d="M5 3h4v1H6v2H5zM7 13h2v1H7z" />
    </>,
  },
  {
    id: 'email', label: '邮箱登录',
    icon: <>
      <path fill="#63381e" d="M1 3h14v1h1v9h-1v1H1v-1H0V4h1z" />
      <path fill="#f3bd69" d="M1 4h14v9H1z" />
      <path fill="#fff0bb" d="M1 4h14v7h-2V9H3v2H1z" />
      <path fill="#ae6936" d="M1 5h2v1h2v1h2v1h2V7h2V6h2V5h2v1h-2v1h-2v1H9v1H7V8H5V7H3V6H1z" />
      <path fill="#fffdf0" d="M1 4h14v1H1z" />
      <path fill="#a03926" d="M6 8h4v3H6z" />
      <path fill="#f5683e" d="M6 8h3v2H6z" />
    </>,
  },
] as const;

export type LoginMethod = typeof methods[number]['id'];

interface Props {
  value: LoginMethod;
  disabled: boolean;
  resetting: boolean;
  onChange: (method: LoginMethod) => void;
}

export default function LoginMethodPicker({ value, disabled, resetting, onChange }: Props) {
  return <div className="valley-login-methods" role="group" aria-label={resetting ? '找回方式' : '登录方式'}>
    {methods.map(({ id, label, icon }) => (!resetting || id !== 'password') && (
      <button key={id} type="button" aria-pressed={value === id} disabled={disabled} onClick={() => onChange(id)}>
        <svg viewBox="0 0 16 16" width="32" height="32" shapeRendering="crispEdges" aria-hidden="true">{icon}</svg>
        {resetting ? (id === 'phone' ? '手机号找回' : '邮箱找回') : label}
      </button>
    ))}
  </div>;
}
