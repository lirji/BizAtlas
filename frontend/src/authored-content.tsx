import { Link } from "react-router";
import { refLink } from "./api";
import { TableScroll } from "./components/presentation";
import type { AuthoredContent } from "./contracts";

export const BLOCK_LABEL = {
  TEXT: "富文本", TABLE: "业务表格", FLOW: "流程步骤", CASE: "业务案例", PROTOTYPE: "页面原型说明",
} as const;

export function RichText({ text }: { text: string }) {
  return <div className="authored-text">{text.split(/\n{2,}/).map((paragraph, i) => <p key={i}>
    {paragraph.split(/(\*\*[^*\n]+\*\*|`[^`\n]+`)/).map((part, index) => {
      if (part.startsWith("**") && part.endsWith("**") && part.length > 4) return <strong key={index}>{part.slice(2, -2)}</strong>;
      if (part.startsWith("`") && part.endsWith("`") && part.length > 2) return <code key={index}>{part.slice(1, -1)}</code>;
      return part;
    })}
  </p>)}</div>;
}

export function AuthoredSections({ content, imagePath, imageQuery = "", imageApi = "/api/v1" }: {
  content: AuthoredContent; imagePath: string; imageQuery?: string; imageApi?: string;
}) {
  return <>
    {content.blocks?.map((block, i) => <section className="preview-section authored-block" key={i}>
      <h3>{block.title}</h3>
      {block.kind === "TABLE" ? <TableScroll label={block.title}>
        <table className="workspace-table">
          <thead><tr>{block.columns.map((column, index) => <th key={index} scope="col">{column}</th>)}</tr></thead>
          <tbody>{block.rows.map((row, index) => <tr key={index}>{row.map((cell, column) =>
            <td key={column}><RichText text={cell} /></td>)}</tr>)}</tbody>
        </table>
      </TableScroll> : block.kind === "FLOW" ? <ol>{block.rows.map(([text], index) => <li key={index}><RichText text={text} /></li>)}</ol> :
        block.rows.map(([text], index) => <RichText key={index} text={text} />)}
    </section>)}
    {content.images.map((image) => <figure className="reader-illustration" key={image.id}>
      <figcaption>{image.caption} · {image.reuse === "ORIGINAL" ? "原创" : "已获许可"}</figcaption>
      <img loading="lazy" src={`${imageApi}${imagePath}/${image.id}${imageQuery}`} alt={image.alt} />
      <p>{image.permissionNote}</p>
      {image.sourceUrl && <a href={image.sourceUrl} target="_blank" rel="noreferrer">查看图片来源</a>}
    </figure>)}
    {content.base && <p><Link to={refLink(content.base, content.base.release)}>查看精确原稿 · 发行 #{content.base.release}</Link></p>}
  </>;
}
