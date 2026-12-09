export class LiveRate {
 level=0;slow=0;fast=0;lastInput=Date.now();limited=false;
 sample(ms:number,limited=false){this.limited=limited;if(ms>800){this.fast=0;if(++this.slow>=3){this.level=Math.min(2,this.level+1);this.slow=0;}}else if(ms<500){this.slow=0;if(++this.fast>=10){this.level=Math.max(0,this.level-1);this.fast=0;}}else{this.fast=0;this.slow=0;}}
 interval(manual:boolean,now=Date.now()){const idle=now-this.lastInput;return Math.max(manual?(idle>=60000?2000:idle>=15000?1000:500):1000,[500,1000,2000][this.level]!,this.limited?1000:0);}
}
