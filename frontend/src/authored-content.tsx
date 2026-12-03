import { Link } from "react-router";
import { useState } from "react";
import { refLink } from "./api";
import { TableScroll } from "./components/presentation";
import type { AuthoredContent, AuthoredImage } from "./contracts";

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

export function AuthoredSections({ content, imagePath, imageQuery = "", imageApi = "/api/v1", imageActions = false }: {
  content: AuthoredContent; imagePath: string; imageQuery?: string; imageApi?: string; imageActions?: boolean;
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
    {content.images.map((image) => {
      const url = `${imageApi}${imagePath}/${image.id}${imageQuery}`;
      return <AuthoredFigure key={url} image={image} url={url} actions={imageActions} />;
    })}
    {content.base && <p><Link to={refLink(content.base, content.base.release)}>查看精确原稿 · 发行 #{content.base.release}</Link></p>}
  </>;
}

function AuthoredFigure({ image, url, actions }: { image: AuthoredImage; url: string; actions: boolean }) {
  const [failed, setFailed] = useState(false);
  return <figure className="reader-illustration">
    <figcaption>{image.caption} · {image.reuse === "ORIGINAL" ? "原创" : "已获许可"}</figcaption>
    {failed ? <p role="status">原图暂时不可读。 <button type="button" className="button" onClick={() => setFailed(false)}>重试图片</button></p>
      : <img loading="lazy" src={url} alt={image.alt} onError={actions ? () => setFailed(true) : undefined} />}
    <p>{image.permissionNote}</p>
    {actions && !failed && <p><a href={url} download={`${image.id}.png`} aria-label={`下载原图 · ${image.caption}`}>下载原图</a></p>}
    {image.sourceUrl && <a href={image.sourceUrl} target="_blank" rel="noreferrer">查看图片来源</a>}
  </figure>;
}
