import {Download} from 'lucide-react';
export default function ApkLink({full=false}:{full?:boolean}) {
 return <a className={`apk-link secondary${full?' full':''}`} href="/download"><Download size={17}/>Tải APK Android</a>;
}
