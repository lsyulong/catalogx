import { useState } from 'react';
import { Empty, Select, Space } from 'antd';
import type { QueryResult } from '../../services/types';

export function ResultChart({ result }: { result: QueryResult }) {
  const [x, setX] = useState(0);
  const [y, setY] = useState(Math.min(1, result.columns.length - 1));
  const points = result.data.items
    .slice(0, 40)
    .map((row) => ({ label: row[x] ?? 'NULL', value: row[y] === null ? NaN : Number(row[y]) }))
    .filter((point) => Number.isFinite(point.value));
  const low = Math.min(0, ...points.map((point) => point.value));
  const high = Math.max(1, ...points.map((point) => point.value));
  const position = (value: number) => 250 - ((value - low) / (high - low)) * 210;
  const zero = position(0);
  const options = result.columns.map((column, index) => ({ label: column.name, value: index }));
  return (
    <>
      <Space wrap style={{ marginBottom: 12 }}>
        维度
        <Select
          aria-label="图表维度"
          value={x}
          options={options}
          onChange={setX}
          style={{ minWidth: 160 }}
        />
        数值
        <Select
          aria-label="图表数值"
          value={y}
          options={options}
          onChange={setY}
          style={{ minWidth: 160 }}
        />
        <small>仅绘制当前页前 40 行的数值预览，精确值以结果表为准。</small>
      </Space>
      {!points.length ? (
        <Empty description="当前列没有可绘制的数值" />
      ) : (
        <svg
          role="img"
          aria-label="查询结果柱状图"
          viewBox="0 0 820 310"
          style={{ width: '100%', maxHeight: 380 }}
        >
          <line x1="45" y1={zero} x2="800" y2={zero} stroke="#cbd5e1" />
          {points.map((point, index) => {
            const width = 730 / points.length;
            const top = Math.min(position(point.value), zero);
            return (
              <g key={index}>
                <title>
                  {point.label}: {point.value}
                </title>
                <rect
                  x={55 + index * width}
                  y={top}
                  width={Math.max(2, width - 5)}
                  height={Math.max(1, Math.abs(position(point.value) - zero))}
                  rx="2"
                  fill="#4668d4"
                />
                {index % Math.max(1, Math.ceil(points.length / 8)) === 0 && (
                  <text
                    x={55 + index * width + width / 2}
                    y="280"
                    textAnchor="middle"
                    fontSize="12"
                    fill="#53657f"
                  >
                    {point.label.slice(0, 14)}
                  </text>
                )}
              </g>
            );
          })}
        </svg>
      )}
    </>
  );
}
