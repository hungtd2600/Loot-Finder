/** Map object-fit:contain content, never the surrounding letterbox. */
export function imagePoint(rect:{left:number;top:number;width:number;height:number},width:number,height:number,x:number,y:number){
 const scale=Math.min(rect.width/width,rect.height/height),w=width*scale,h=height*scale;
 const px=(x-rect.left-(rect.width-w)/2)/w,py=(y-rect.top-(rect.height-h)/2)/h;
 return px>=0&&px<=1&&py>=0&&py<=1?{x:px,y:py}:null;
}
