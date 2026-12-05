import type {Metadata} from 'next';
import './styles.css';
export const metadata:Metadata={title:'Loot Finder · Quản trị thiết bị',description:'Điều khiển và theo dõi các thiết bị Loot Finder của bạn.'};
export default function Layout({children}:{children:React.ReactNode}) {return <html lang="vi"><body>{children}</body></html>;}
