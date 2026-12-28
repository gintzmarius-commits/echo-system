# Une fenêtre pleine d'écran avec des couleurs et du texte, pour voir ce que le verre courbe.
import tkinter as tk
r=tk.Tk(); l,h=r.winfo_screenwidth(),r.winfo_screenheight(); r.geometry(f'{l}x{h-90}+0+0'); c=tk.Canvas(r,width=l,height=h,bg='white',highlightthickness=0); c.pack()
for i in range(0,h,34): c.create_text(l-560,i,anchor='w',text='Regarde la vue, on est arrivés tout en haut avec Léa et Hugo ce matin',font=('Segoe UI',13),fill='#123')
c.create_oval(l-330,h-260,l-190,h-120,fill='#ff963c',outline=''); c.create_rectangle(l-140,h-330,l-90,h-90,fill='#0b63e5',outline='')
r.after(40000,r.destroy); r.mainloop()
