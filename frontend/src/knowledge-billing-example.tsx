import { useId, useState } from "react";
import { Button, InputNumber } from "antd";
import type { HybridBillingExample } from "./contracts";

const CENTS_PER_YUAN = 100;
const formatMoney = new Intl.NumberFormat("zh-CN", {
  style: "currency", currency: "CNY", currencyDisplay: "narrowSymbol",
});
const formatCount = new Intl.NumberFormat("zh-CN");

export function HybridBillingCalculator({ example }: { example: HybridBillingExample }) {
  const id = useId();
  const seatPrice = example.seatFeeCents / CENTS_PER_YUAN;
  const [seats, setSeats] = useState<number | null>(example.seats);
  const [price, setPrice] = useState<number | null>(seatPrice);
  const [calls, setCalls] = useState<number | null>(example.calls);

  const valid = seats !== null && price !== null && calls !== null;
  const extraCalls = valid ? Math.max(0, calls - example.includedCalls) : 0;
  // 以分计算，并按完整超额明细四舍五入一次，避免逐调用舍入使小额用量变为零。
  const overageFee = Math.floor(
    (extraCalls * example.overageUnitFeeCents + Math.floor(example.overageUnit / 2)) / example.overageUnit,
  );
  const seatFee = valid ? seats * Math.round(price * CENTS_PER_YUAN) : 0;
  const money = (cents: number) => formatMoney.format(cents / CENTS_PER_YUAN);
  const reset = () => {
    setSeats(example.seats);
    setPrice(seatPrice);
    setCalls(example.calls);
  };

  return (
    <figure className="reader-comparison reader-billing">
      <figcaption>SaaS 混合计费试算 · 模拟数据</figcaption>
      <p>月费含 {formatCount.format(example.includedCalls)} 次调用。超额部分每 {formatCount.format(example.overageUnit)} 次收取 {money(example.overageUnitFeeCents)}，按实际次数比例计费。</p>
      <div className="reader-billing-inputs">
        <label htmlFor={`${id}-seats`}>企业付费席位数
          <InputNumber id={`${id}-seats`} value={seats} onChange={setSeats} min={0} max={10000} precision={0} />
        </label>
        <label htmlFor={`${id}-price`}>每席月费（元）
          <InputNumber id={`${id}-price`} value={price} onChange={setPrice} min={0} max={10000} precision={2} step={0.01} />
        </label>
        <label htmlFor={`${id}-calls`}>当月有效调用次数
          <InputNumber id={`${id}-calls`} value={calls} onChange={setCalls} min={0} max={100000000} precision={0} step={1000} />
        </label>
      </div>
      <Button onClick={reset} size="small">恢复示例</Button>
      <div aria-live="polite">
        {valid ? (
          <>
            <dl className="reader-comparison-values">
              <div><dt>基础订阅</dt><dd>{money(example.baseFeeCents)}</dd></div>
              <div><dt>席位费用</dt><dd>{money(seatFee)}</dd></div>
              <div><dt>超额调用费</dt><dd>{money(overageFee)}</dd></div>
            </dl>
            <p>每月预计费用 <strong>{money(example.baseFeeCents + seatFee + overageFee)}</strong></p>
          </>
        ) : <p role="status">填写席位、单价和调用次数即可更新试算。</p>}
      </div>
    </figure>
  );
}
