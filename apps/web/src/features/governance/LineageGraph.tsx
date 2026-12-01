import { Empty } from 'antd';
import type { components } from '../../services/generated/api';
type S = components['schemas'];
export function LineageGraph({
  assetId,
  edges,
  assets,
  onSelect,
}: {
  assetId: string;
  edges: S['LineageEdge'][];
  assets: S['Asset'][];
  onSelect?: (asset: S['Asset']) => void;
}) {
  if (!edges.length) return <Empty description="尚未接收血缘事件" />;
  const byId = new Map(assets.map((asset) => [asset.id, asset]));
  const visible = edges.filter((edge) => byId.has(edge.sourceId) && byId.has(edge.targetId));
  const upstream = [
    ...new Set(visible.filter((edge) => edge.targetId === assetId).map((edge) => edge.sourceId)),
  ];
  const downstream = [
    ...new Set(visible.filter((edge) => edge.sourceId === assetId).map((edge) => edge.targetId)),
  ];
  const height = Math.max(240, Math.max(upstream.length, downstream.length) * 72 + 40);
  const center = { x: 420, y: height / 2 };
  const node = (id: string, x: number, y: number) => {
    const asset = byId.get(id);
    if (!asset) return null;
    return (
      <g
        key={`${id}:${x}`}
        transform={`translate(${x},${y})`}
        role={onSelect ? 'button' : undefined}
        tabIndex={onSelect ? 0 : undefined}
        aria-label={`查看资产 ${asset.name}`}
        onClick={() => onSelect?.(asset)}
        onKeyDown={(event) => {
          if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault();
            onSelect?.(asset);
          }
        }}
        style={{ cursor: onSelect ? 'pointer' : 'default' }}
      >
        <title>{asset.qualifiedName}</title>
        <rect
          x={-90}
          y={-28}
          width={180}
          height={56}
          rx={8}
          fill={id === assetId ? '#eaf0ff' : '#fff'}
          stroke="#c7d3e7"
        />
        <text textAnchor="middle" y={-2} fill="#172d49" fontSize={14}>
          {asset.name.length > 18 ? asset.name.slice(0, 18) + '…' : asset.name}
        </text>
        <text textAnchor="middle" y={17} fill="#536a84" fontSize={12}>
          {asset.qualifiedName.split('.').slice(0, -1).join('.').slice(-23)}
        </text>
      </g>
    );
  };
  return (
    <>
      <p>箭头表示数据流向；当前展示已上报的一跳依赖，点击节点查看资产。</p>
      <div
        style={{ overflow: 'auto', maxHeight: 480, border: '1px solid #e3e8f0', borderRadius: 8 }}
      >
        <svg
          role="group"
          aria-label="资产血缘关系图"
          viewBox={`0 0 840 ${height}`}
          style={{ minWidth: 700, width: '100%', height }}
        >
          <defs>
            <marker
              id={`arrow-${assetId}`}
              markerWidth="8"
              markerHeight="8"
              refX="7"
              refY="4"
              orient="auto"
            >
              <path d="M0,0 L8,4 L0,8 Z" fill="#718096" />
            </marker>
          </defs>
          {upstream.map((id, index) => (
            <g key={`up-${id}`}>
              <path
                d={`M220 ${40 + index * 72} C300 ${40 + index * 72},300 ${center.y},330 ${center.y}`}
                fill="none"
                stroke="#a4b4ca"
                markerEnd={`url(#arrow-${assetId})`}
              />
              {node(id, 130, 40 + index * 72)}
            </g>
          ))}
          {downstream.map((id, index) => (
            <g key={`down-${id}`}>
              <path
                d={`M510 ${center.y} C560 ${center.y},560 ${40 + index * 72},620 ${40 + index * 72}`}
                fill="none"
                stroke="#a4b4ca"
                markerEnd={`url(#arrow-${assetId})`}
              />
              {node(id, 710, 40 + index * 72)}
            </g>
          ))}
          {node(assetId, center.x, center.y)}
        </svg>
      </div>
    </>
  );
}
