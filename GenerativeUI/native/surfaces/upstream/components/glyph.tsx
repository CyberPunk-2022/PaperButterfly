// The markup comes only from the packaged Lucide icon set.
export function Glyph({name,size=16}: {name:string,size?:number}) {
  return <span aria-hidden="true" style={{display:"inline-flex",width:size,height:size}} dangerouslySetInnerHTML={{__html:__GLYPHS__[name] ?? ""}}/>;
}
