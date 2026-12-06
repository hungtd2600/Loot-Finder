'use client';
import {useCallback,useEffect,useRef,useState} from 'react';

/** Identical polling failures stay dismissed until an explicit reset or recovery. */
export function useFeedback() {
 const [value,update]=useState('');const previous=useRef('');
 const set=useCallback((message:string)=>{if(message&&previous.current===message)return;previous.current=message;update(message);},[]);
 useEffect(()=>{if(!value)return;const timer=setTimeout(()=>update(''),4000);return()=>clearTimeout(timer);},[value]);
 return [value,set] as const;
}
